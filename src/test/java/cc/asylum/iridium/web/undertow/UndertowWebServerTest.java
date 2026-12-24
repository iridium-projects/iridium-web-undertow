package cc.asylum.iridium.web.undertow;

import cc.asylum.iridium.core.bean.BeanPool;
import cc.asylum.iridium.web.config.WebServerConfig;
import cc.asylum.iridium.web.response.Response;
import cc.asylum.iridium.web.response.ResponseType;
import cc.asylum.iridium.web.router.Handler;
import cc.asylum.iridium.web.router.Request;
import cc.asylum.iridium.web.router.Router;
import cc.asylum.iridium.web.webserver.WebRegistrar;
import cc.asylum.iridium.web.webserver.WebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class UndertowWebServerTest {

  private UndertowWebServer server;

  @AfterEach
  void stop() {
    if (server != null) {
      server.stop();
    }
    BeanPool.instance().clear();
  }

  @Test
  void servesRoutesHeadersAndQuery() throws Exception {
    final int port = freePort();
    server = started(port, routes());

    final HttpResponse<String> got = send(port, HttpRequest.newBuilder(URI.create(url(port, "/ping?x=1"))).GET().build());
    assertEquals(200, got.statusCode());
    assertEquals("pong", got.body());
    assertEquals("text/plain; charset=utf-8", got.headers().firstValue("content-type").orElseThrow());
    assertEquals("1", got.headers().firstValue("x-trace").orElseThrow());

    final HttpResponse<String> posted = send(port, HttpRequest.newBuilder(URI.create(url(port, "/echo")))
        .header("Content-Type", "text/plain")
        .POST(HttpRequest.BodyPublishers.ofString("hello"))
        .build());
    assertEquals(201, posted.statusCode());
    assertEquals("/created", posted.headers().firstValue("location").orElseThrow());
    assertEquals("hello", posted.body());

    final HttpResponse<byte[]> bytes = client().send(
        HttpRequest.newBuilder(URI.create(url(port, "/bytes"))).GET().build(),
        HttpResponse.BodyHandlers.ofByteArray());
    assertEquals(200, bytes.statusCode());
    assertEquals("application/octet-stream", bytes.headers().firstValue("content-type").orElseThrow());
    assertEquals(3, bytes.body().length);

    final HttpResponse<String> json = send(port, HttpRequest.newBuilder(URI.create(url(port, "/json"))).GET().build());
    assertEquals(200, json.statusCode());
    assertTrue(json.headers().firstValue("content-type").orElseThrow().contains("json"));
    assertTrue(json.body().contains("ok"));

    final HttpResponse<String> empty = send(port, HttpRequest.newBuilder(URI.create(url(port, "/empty"))).GET().build());
    assertEquals(204, empty.statusCode());
    assertEquals(0, empty.body().length());
  }

  @Test
  void bodyControllerRunsOffTheIoThread() throws Exception {
    final int port = freePort();
    final AtomicReference<Boolean> virtual = new AtomicReference<>();
    final Router router = new Router();
    router.register("POST", "/thread", reading(request -> {
      virtual.set(Thread.currentThread().isVirtual());
      return Response.ok("ok");
    }));
    server = started(port, router);

    final HttpResponse<String> response = send(
        port,
        HttpRequest.newBuilder(URI.create(url(port, "/thread")))
            .POST(HttpRequest.BodyPublishers.ofString("body"))
            .build());
    assertEquals(200, response.statusCode());
    assertEquals(Boolean.TRUE, virtual.get());
  }

  @Test
  void blockingHandlersRunOffTheIoThread() throws Exception {
    final int port = freePort();
    final AtomicReference<Boolean> virtual = new AtomicReference<>();
    final Router router = new Router();
    router.register("GET", "/blocking", new Handler() {
      @Override
      public Response<?> handle(final Request request) {
        virtual.set(Thread.currentThread().isVirtual());
        return Response.ok("ok");
      }

      @Override
      public boolean blocking() {
        return true;
      }
    });
    server = started(port, router, WebServerConfig.defaults());

    final HttpResponse<String> response = send(
        port,
        HttpRequest.newBuilder(URI.create(url(port, "/blocking"))).GET().build());
    assertEquals(200, response.statusCode());
    assertEquals(Boolean.TRUE, virtual.get());
  }

  @Test
  void offloadAllDispatchesNonBodyHandlersToVirtualThreads() throws Exception {
    final int port = freePort();
    final AtomicReference<Boolean> virtual = new AtomicReference<>();
    final Router router = new Router();
    router.register("GET", "/thread", request -> {
      virtual.set(Thread.currentThread().isVirtual());
      return Response.ok("ok");
    });
    server = started(port, router, new WebServerConfig("0.0.0.0", 8080, true));

    final HttpResponse<String> response = send(
        port,
        HttpRequest.newBuilder(URI.create(url(port, "/thread"))).GET().build());
    assertEquals(200, response.statusCode());
    assertEquals(Boolean.TRUE, virtual.get());
  }

  @Test
  void missingRouteIs404() throws Exception {
    final int port = freePort();
    server = started(port, routes());
    final HttpResponse<String> missing = send(port, HttpRequest.newBuilder(URI.create(url(port, "/nope"))).GET().build());
    assertEquals(404, missing.statusCode());
  }

  @Test
  void rejectsBodiesOverTheLimit() throws Exception {
    final int port = freePort();
    final Router router = new Router();
    router.register("POST", "/huge", reading(request -> {
      try (InputStream input = request.input()) {
        input.readAllBytes();
      }
      return Response.ok("nope");
    }));
    server = started(port, router);

    final HttpResponse<String> response = send(port, HttpRequest.newBuilder(URI.create(url(port, "/huge")))
        .POST(HttpRequest.BodyPublishers.ofByteArray(new byte[1_048_577]))
        .build());
    assertEquals(413, response.statusCode());
    assertTrue(response.body().contains("Payload Too Large"));
  }

  @Test
  void unhandledHandlerFailureBecomes500() throws Exception {
    final int port = freePort();
    final Router router = new Router();
    router.register("GET", "/boom", request -> {
      throw new IllegalStateException("boom");
    });
    server = started(port, router);

    final HttpResponse<String> response = send(port, HttpRequest.newBuilder(URI.create(url(port, "/boom"))).GET().build());
    assertEquals(500, response.statusCode());
    assertTrue(response.body().contains("Internal Server Error"));
  }

  @Test
  void serializationFailureBecomes500() throws Exception {
    final int port = freePort();
    final Router router = new Router();
    router.register("GET", "/xml", request -> Response.ok()
        .responseType(ResponseType.XML)
        .body(java.util.Map.of("ok", true)));
    server = started(port, router);

    final HttpResponse<String> response = send(port, HttpRequest.newBuilder(URI.create(url(port, "/xml"))).GET().build());
    assertEquals(500, response.statusCode());
    assertEquals("text/plain; charset=utf-8", response.headers().firstValue("content-type").orElseThrow());
    assertTrue(response.body().contains("Internal Server Error"));
  }

  @Test
  void nullHandlerResponseBecomes500() throws Exception {
    final int port = freePort();
    final Router router = new Router();
    router.register("GET", "/null", request -> null);
    server = started(port, router);

    final HttpResponse<String> response = send(port, HttpRequest.newBuilder(URI.create(url(port, "/null"))).GET().build());
    assertEquals(500, response.statusCode());
    assertTrue(response.body().contains("Internal Server Error"));
  }

  @Test
  void registerRoutesLoadsRegistrarsAndStopSucceeds() {
    server = new UndertowWebServer(WebServerConfig.defaults());

    server.registerRoutes();
    server.stop();
    server = null;
  }

  @Test
  void startLoadsRoutesWhenNoneAreRegistered() throws Exception {
    final int port = freePort();
    server = new UndertowWebServer(WebServerConfig.defaults());
    server.start(port, "127.0.0.1");

    final HttpResponse<String> response = send(port, HttpRequest.newBuilder(URI.create(url(port, "/"))).GET().build());
    assertEquals(404, response.statusCode());
  }

  @Test
  void startFailsWhenThePortIsTaken() throws Exception {
    try (ServerSocket held = new ServerSocket(0)) {
      server = new UndertowWebServer(WebServerConfig.defaults());
      assertThrows(RuntimeException.class, () -> server.start(held.getLocalPort(), "127.0.0.1"));
    }
  }

  @Test
  void exchangeRoundTripsThroughTheClient() throws Exception {
    final int port = freePort();
    server = started(port, routes());
    final byte[] body = server.exchange("http://127.0.0.1:" + port, "GET", "/ping", null, null);
    assertEquals("pong", new String(body, StandardCharsets.UTF_8));
  }

  @Test
  void registrarCanBeInstalled() {
    final Router router = new Router();
    final WebRegistrar registrar = target -> target.register("GET", "/x", request -> Response.ok("x"));
    registrar.register(router);
    assertEquals(1, router.getRoutes().size());
  }

  @Test
  void discoversWebServerAndConfigViaBeanPool() {
    BeanPool.initialize();
    try {
      assertTrue(BeanPool.instance().find(WebServerConfig.class).isPresent());
      assertInstanceOf(UndertowWebServer.class, WebServer.find().orElseThrow());
      assertInstanceOf(UndertowWebServer.class, WebServer.load());
    } finally {
      BeanPool.instance().clear();
    }
  }

  private static UndertowWebServer started(final int port, final Router router) throws Exception {
    return started(port, router, WebServerConfig.defaults());
  }

  private static UndertowWebServer started(
      final int port,
      final Router router,
      final WebServerConfig config) throws Exception {
    final UndertowWebServer server = new UndertowWebServer(config);
    final Field field = UndertowWebServer.class.getDeclaredField("router");
    field.setAccessible(true);
    field.set(server, router);
    server.start(port, "127.0.0.1");
    return server;
  }

  private static Router routes() {
    final Router router = new Router();
    router.register("GET", "/ping", request -> Response.status(200).header("X-Trace", "1").body("pong"));
    router.register("POST", "/echo", reading(request -> Response.created("/created").body(new String(request.body(), StandardCharsets.UTF_8))));
    router.register("GET", "/bytes", request -> Response.ok(new byte[] {1, 2, 3}));
    router.register("GET", "/json", request -> Response.ok(java.util.Map.of("ok", true)));
    router.register("GET", "/empty", request -> Response.noContent().build());
    return router;
  }

  private static Handler reading(final Handler handler) {
    return new Handler() {
      @Override
      public Response<?> handle(final Request request) throws Exception {
        return handler.handle(request);
      }

      @Override
      public boolean readsBody() {
        return true;
      }
    };
  }

  private static HttpResponse<String> send(final int port, final HttpRequest request) throws Exception {
    return client().send(request, HttpResponse.BodyHandlers.ofString());
  }

  private static HttpClient client() {
    return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
  }

  private static String url(final int port, final String path) {
    return "http://127.0.0.1:" + port + path;
  }

  private static int freePort() throws Exception {
    try (ServerSocket socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    }
  }
}
