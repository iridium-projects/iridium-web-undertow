package cc.asylum.iridium.web.undertow;

import cc.asylum.iridium.core.annotation.Internal;
import cc.asylum.iridium.core.result.Result;
import cc.asylum.iridium.web.response.ResponseWriter;
import cc.asylum.iridium.web.router.Request;
import cc.asylum.iridium.web.router.Router;
import cc.asylum.iridium.web.webserver.WebServer;
import cc.asylum.iridium.web.response.Response;
import cc.asylum.iridium.web.undertow.client.UndertowClients;
import io.undertow.Undertow;
import io.undertow.server.BlockingHttpExchange;
import io.undertow.server.HttpServerExchange;
import io.undertow.server.RequestTooBigException;
import io.undertow.util.HeaderMap;
import io.undertow.util.HeaderValues;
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
import java.util.List;
import java.util.Map;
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

  private final ResponseWriter responseWriter = new ResponseWriter();
  private Undertow undertow;
  private Router router;

  /**
   * Starts the Undertow server on the given host and port.
   *
   * @param port the port to listen on
   * @param host the host to bind to
   */
  @Override
  public void start(final int port, final String host) {
    if (router == null) {
      router = Router.load();
    }

    undertow = Undertow.builder()
      .addHttpListener(port, host)
      .setHandler(this::handle)
      .build();

    undertow.start();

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
   * @param baseUrl the base URL of the target server
   * @param method the HTTP method
   * @param path the request path
   * @param contentType the request content type, or {@code null}
   * @param body the request body, or {@code null}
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
      final Request request = toRequest(exchange);
      if (exchange.isInIoThread()) {
        exchange.dispatch(VIRTUAL, _ -> invoke(exchange, request));
        return;
      }

      invoke(exchange, request);
    } catch (final Exception e) {
      log.error("Unhandled exception while processing {} {}", exchange.getRequestMethod(), exchange.getRequestURI(), e);
      sendError(exchange);
    }
  }

  private void invoke(final HttpServerExchange exchange, final Request request) {
    try {
      write(exchange, router.dispatch(request));
    } catch (final RequestTooBigException tooLarge) {
      sendStatus(exchange, 413, "Payload Too Large");
    } catch (final Exception e) {
      log.error("Unhandled exception while processing {} {}", exchange.getRequestMethod(), exchange.getRequestURI(), e);
      sendError(exchange);
    }
  }

  private Request toRequest(final HttpServerExchange exchange) {
    final String path = exchange.getRequestURI();
    final boolean body = router != null && router.readsBody(exchange.getRequestMethod().toString(), path);

    return new Request(
      exchange.getRequestMethod().toString(),
      path,
      Request.split(path),
      headers(exchange.getRequestHeaders()),
      query(exchange),
      body ? () -> open(exchange) : null);
  }

  private static Map<String, Deque<String>> query(final HttpServerExchange exchange) {
    final Map<String, Deque<String>> source = exchange.getQueryParameters();
    if (source.isEmpty()) {
      return Map.of();
    }

    final Map<String, Deque<String>> query = new LinkedHashMap<>(source.size());
    for (final Map.Entry<String, Deque<String>> entry : source.entrySet()) {
      query.put(entry.getKey(), new ArrayDeque<>(entry.getValue()));
    }

    return query;
  }

  private static Map<String, List<String>> headers(final HeaderMap source) {
    final Map<String, List<String>> headers = new LinkedHashMap<>();
    for (final HeaderValues values : source) {
      headers.put(values.getHeaderName().toString(), List.copyOf(values));
    }

    return headers;
  }

  private static InputStream open(final HttpServerExchange exchange) {
    exchange.setMaxEntitySize(MAX_ENTITY_SIZE);

    final BlockingHttpExchange previous = exchange.startBlocking();
    if (previous != null) {
      close(previous);
    }

    return exchange.getInputStream();
  }

  private static void close(final BlockingHttpExchange exchange) {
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
        exchange.getRequestMethod(), exchange.getRequestURI());
      sendError(exchange);
      return;
    }

    final Result<byte[], Exception> bodyResult = responseWriter.writeBody(response);
    if (bodyResult.isErr()) {
      log.error("Unable to serialize response for {} {}",
        exchange.getRequestMethod(), exchange.getRequestURI(), bodyResult.unwrapErr());
      sendError(exchange);
      return;
    }

    final byte[] body = bodyResult.unwrap();

    exchange.setStatusCode(response.status());
    response.headers().forEach((name, value) -> exchange.getResponseHeaders().put(new HttpString(name), value));

    final String contentType = responseWriter.contentType(response);
    if (contentType == null || contentType.isBlank()) {
      exchange.getResponseHeaders().remove(Headers.CONTENT_TYPE);
    } else {
      exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, contentType);
    }

    exchange.getResponseHeaders().put(Headers.CONTENT_LENGTH, body.length);
    exchange.getResponseSender().send(ByteBuffer.wrap(body));
  }

  private void sendError(final HttpServerExchange exchange) {
    sendStatus(exchange, 500, "Internal Server Error");
  }

  private void sendStatus(final HttpServerExchange exchange, final int status, final String message) {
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
