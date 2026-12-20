package cc.asylum.iridium.web.undertow;

import cc.asylum.iridium.core.annotation.Internal;
import cc.asylum.iridium.core.result.Result;
import cc.asylum.iridium.web.response.ResponseWriter;
import cc.asylum.iridium.web.router.Request;
import cc.asylum.iridium.web.router.Router;
import cc.asylum.iridium.web.webserver.WebServer;
import cc.asylum.iridium.web.response.Response;
import cc.asylum.iridium.web.undertow.client.UndertowClients;
import cc.asylum.iridium.web.undertow.config.WebServerConfig;
import io.undertow.Undertow;
import io.undertow.server.BlockingHttpExchange;
import io.undertow.server.DefaultByteBufferPool;
import io.undertow.server.HttpServerExchange;
import io.undertow.server.RequestTooBigException;
import io.undertow.util.Headers;
import io.undertow.util.HttpString;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * {@link WebServer} implementation backed by an embedded Undertow server.
 */
@Slf4j
@Internal
public final class UndertowWebServer implements WebServer {

  private static final long MAX_ENTITY_SIZE = 1_048_576L;
  private static final ExecutorService VIRTUAL = Executors.newVirtualThreadPerTaskExecutor();
  private static final ConcurrentHashMap<String, HttpString> RESPONSE_HEADER_NAMES = new ConcurrentHashMap<>();

  private final ResponseWriter responseWriter = new ResponseWriter();
  private final boolean offloadAll;
  private Undertow undertow;
  private Router router;

  /**
   * Creates a server with the default configuration.
   */
  public UndertowWebServer() {
    this(false);
  }

  /**
   * Creates a server with the given configuration.
   *
   * @param config the bound Undertow server configuration
   */
  public UndertowWebServer(final WebServerConfig config) {
    this(config != null && config.offloadAll());
  }

  private UndertowWebServer(final boolean offloadAll) {
    this.offloadAll = offloadAll;
  }

  /**
   * Starts the Undertow server on the given host and port.
   *
   * @param port the port to listen on
   * @param host the host to bind to
   */
  @Override
  public void start(final int port, final String host) {
    if (this.router == null) {
      this.router = Router.load();
    }

    this.undertow = Undertow.builder()
      .setByteBufferPool(new DefaultByteBufferPool(true, 16 * 1024 - 20, 1024, 0))
      .addHttpListener(port, host)
      .setHandler(this::handle)
      .build();

    this.undertow.start();

    log.info("Undertow server started on {}:{}", host, port);
  }

  /**
   * Reloads the router from the classpath.
   */
  @Override
  public void registerRoutes() {
    router = Router.load();
  }

  /**
   * Sends a request to a remote Iridium server.
   *
   * @param baseUrl     the base URL of the target server
   * @param method      the HTTP method
   * @param path        the request path
   * @param contentType the request content type, or {@code null}
   * @param body        the request body, or {@code null}
   * @return the response body
   */
  @Override
  public byte[] exchange(
    final String baseUrl,
    final String method,
    final String path,
    final String contentType,
    final byte[] body) {
    return UndertowClients.exchange(baseUrl, method, path, contentType, body);
  }

  /**
   * Stops the Undertow server.
   */
  @Override
  public void stop() {
    log.info("Stopping Undertow server");
    WebServer.super.stop();

    if (undertow != null) {
      undertow.stop();
    }
  }

  private void handle(final HttpServerExchange exchange) {
    try {
      final String method = exchange.getRequestMethod().toString();
      final String path = exchange.getRequestURI();
      final boolean body = router != null && router.readsBody(method, path);
      final boolean offload = offloadAll || (router != null && router.requiresOffload(method, path));

      final Request request = toRequest(exchange, method, path, body);
      if (exchange.isInIoThread() && offload) {
        exchange.dispatch(VIRTUAL, _ -> this.invoke(exchange, request));
        return;
      }

      this.invoke(exchange, request);
    } catch (final Exception e) {
      log.error("Unhandled exception while processing {} {}", exchange.getRequestMethod(), exchange.getRequestURI(), e);
      sendError(exchange);
    }
  }

  private void invoke(
    final HttpServerExchange exchange,
    final Request request
  ) {
    try {
      this.write(exchange, router.dispatch(request));
    } catch (final RequestTooBigException tooLarge) {
      sendStatus(exchange, 413, "Payload Too Large");
    } catch (final Exception e) {
      log.error("Unhandled exception while processing {} {}", exchange.getRequestMethod(), exchange.getRequestURI(), e);
      sendError(exchange);
    }
  }

  private Request toRequest(
    final HttpServerExchange exchange,
    final String method,
    final String path,
    final boolean body
  ) {
    return Request.withHeaderSource(
      method,
      path,
      null,
      new UndertowHeaders(exchange.getRequestHeaders()),
      this.query(exchange),
      body ? () -> this.open(exchange) : null);
  }

  private Map<String, Deque<String>> query(final HttpServerExchange exchange) {
    final var source = exchange.getQueryParameters();
    if (source.isEmpty()) {
      return Map.of();
    }

    final Map<String, Deque<String>> query = new LinkedHashMap<>(source.size());
    for (final var entry : source.entrySet()) {
      query.put(entry.getKey(), new ArrayDeque<>(entry.getValue()));
    }

    return query;
  }


  private InputStream open(final HttpServerExchange exchange) {
    exchange.setMaxEntitySize(MAX_ENTITY_SIZE);

    final BlockingHttpExchange previous = exchange.startBlocking();
    if (previous != null) {
      this.close(previous);
    }

    return exchange.getInputStream();
  }

  private void close(final BlockingHttpExchange exchange) {
    try {
      exchange.close();
    } catch (final IOException e) {
      log.error("Failed to close the previous blocking exchange", e);
    }
  }

  private void write(
    final HttpServerExchange exchange,
    final Response<?> response) {
    if (response == null) {

      log.error("Handler returned no response for {} {}",
        exchange.getRequestMethod(),
        exchange.getRequestURI()
      );

      this.sendError(exchange);
      return;
    }

    final Result<byte[], Exception> bodyResult = responseWriter.writeBody(response);
    if (bodyResult.isErr()) {
      log.error("Unable to serialize response for {} {}",
        exchange.getRequestMethod(),
        exchange.getRequestURI(),
        bodyResult.unwrapErr()
      );

      this.sendError(exchange);
      return;
    }

    final byte[] body = bodyResult.unwrap();

    exchange.setStatusCode(response.status());
    response.headers().forEach((name, value) ->
      exchange.getResponseHeaders().put(this.responseHeaderName(name), value));

    final String contentType = responseWriter.contentType(response);
    if (contentType == null || contentType.isBlank()) {
      exchange.getResponseHeaders().remove(Headers.CONTENT_TYPE);
    } else {
      exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, contentType);
    }

    exchange.getResponseHeaders().put(Headers.CONTENT_LENGTH, body.length);
    exchange.getResponseSender().send(ByteBuffer.wrap(body));
  }

  private HttpString responseHeaderName(final String name) {
    final HttpString cached = RESPONSE_HEADER_NAMES.get(name);
    if (cached != null) {
      return cached;
    }

    return RESPONSE_HEADER_NAMES.computeIfAbsent(name, HttpString::new);
  }

  private void sendError(final HttpServerExchange exchange) {
    this.sendStatus(exchange, 500, "Internal Server Error");
  }

  private void sendStatus(
    final HttpServerExchange exchange,
    final int status,
    final String message
  ) {
    if (exchange.isResponseStarted()) {
      return;
    }

    try {
      final byte[] body = message.getBytes(StandardCharsets.UTF_8);

      exchange.setStatusCode(status);
      exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "text/plain; charset=utf-8");
      exchange.getResponseHeaders().put(Headers.CONTENT_LENGTH, body.length);
      exchange.getResponseSender().send(ByteBuffer.wrap(body));
    } catch (final Exception nested) {
      log.error("Failed to send error response", nested);
    }
  }
}
