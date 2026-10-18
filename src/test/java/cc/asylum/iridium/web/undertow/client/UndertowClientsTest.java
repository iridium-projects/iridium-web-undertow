package cc.asylum.iridium.web.undertow.client;

import io.undertow.Undertow;
import io.undertow.server.handlers.BlockingHandler;
import io.undertow.util.Headers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.InputStream;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.net.URI;

final class UndertowClientsTest {

  private Undertow server;

  @AfterEach
  void stop() {
    if (server != null) {
      server.stop();
    }
  }

  @Test
  void exchangesEveryMethodAndAnEmptyBody() throws Exception {
    final int port = freePort();
    server = Undertow.builder()
        .addHttpListener(port, "127.0.0.1")
        .setHandler(new BlockingHandler(exchange -> {
          final String method = exchange.getRequestMethod().toString();
          final byte[] incoming = exchange.getInputStream().readAllBytes();
          exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "text/plain");
          if ("HEAD".equals(method)) {
            exchange.setStatusCode(200);
            return;
          }
          exchange.getResponseSender().send(method + " " + exchange.getRequestURI() + " " + incoming.length);
        }))
        .build();
    server.start();

    final String base = "http://127.0.0.1:" + port;
    assertEqualsText("GET /items 0", UndertowClients.exchange(base, "GET", "/items", null, null));
    assertEqualsText("POST /items 4", UndertowClients.exchange(base, "POST", "/items", "text/plain", "body".getBytes(StandardCharsets.UTF_8)));
    assertEqualsText("PUT / 0", UndertowClients.exchange(base, "PUT", "", null, new byte[0]));
    assertEqualsText("PATCH /x 1", UndertowClients.exchange(base, "PATCH", "/x", "application/octet-stream", new byte[] {1}));
    assertEqualsText("DELETE /x 0", UndertowClients.exchange(base, "DELETE", "/x", null, null));
    assertEqualsText("OPTIONS /x 0", UndertowClients.exchange(base, "OPTIONS", "/x", " ", null));
    assertArrayEquals(new byte[0], UndertowClients.exchange(base, "HEAD", "/x", null, null));
    assertEqualsText("GET /x 0", UndertowClients.exchange(base, "TRACE", "/x", null, null));
  }

  @Test
  void httpsExchangeUsesTheSslPath() throws Exception {
    final int port = freePort();
    final SSLContext context = ssl();
    server = Undertow.builder()
        .addHttpsListener(port, "127.0.0.1", context)
        .setHandler(exchange -> exchange.getResponseSender().send("secure"))
        .build();
    server.start();

    SSLContext.setDefault(context);
    assertEqualsText("secure", UndertowClients.exchange("https://127.0.0.1:" + port, "GET", "/", null, null));
  }

  @Test
  void errorStatusIncludesTheBody() throws Exception {
    final int port = freePort();
    server = Undertow.builder()
        .addHttpListener(port, "127.0.0.1")
        .setHandler(exchange -> {
          exchange.setStatusCode(418);
          exchange.getResponseSender().send("short");
        })
        .build();
    server.start();

    final IllegalStateException failure = assertThrows(
        IllegalStateException.class,
        () -> UndertowClients.exchange("http://127.0.0.1:" + port, "GET", "/nope", null, null));
    assertTrue(failure.getMessage().contains("418"));
    assertTrue(failure.getMessage().contains("short"));
  }

  @Test
  void requestHelpersCoverHostMethodAndBlankPath() throws Exception {
    final Method method = UndertowClients.class.getDeclaredMethod("method", String.class);
    method.setAccessible(true);
    assertEquals("DELETE", method.invoke(null, "DELETE").toString());
    assertEquals("GET", method.invoke(null, "NOPE").toString());

    final Method host = UndertowClients.class.getDeclaredMethod("host", URI.class);
    host.setAccessible(true);
    assertEquals("example.test", host.invoke(null, URI.create("http://example.test/a")));
    assertEquals("example.test:9", host.invoke(null, URI.create("http://example.test:9/a")));

    final Method close = UndertowClients.class.getDeclaredMethod("close", java.nio.channels.Channel.class);
    close.setAccessible(true);
    close.invoke(null, new Object[] {null});
  }

  @Test
  void connectTimeoutAndBadSchemeFail() {
    final IllegalStateException missing = assertThrows(
        IllegalStateException.class,
        () -> UndertowClients.exchange("http://127.0.0.1:1", "GET", "/", null, null));
    assertTrue(missing.getMessage().contains("Failed to connect"));

    assertThrows(
        IllegalStateException.class,
        () -> UndertowClients.exchange("ftp://127.0.0.1", "GET", "/", null, null));
  }

  @Test
  void oversizedResponseIsRejected() throws Exception {
    final int port = freePort();
    server = Undertow.builder()
        .addHttpListener(port, "127.0.0.1")
        .setHandler(exchange -> {
          exchange.getResponseHeaders().put(Headers.CONTENT_LENGTH, 1_048_577);
          exchange.getResponseSender().send(java.nio.ByteBuffer.wrap(new byte[1_048_577]));
        })
        .build();
    server.start();

    final IllegalStateException failure = assertThrows(
        IllegalStateException.class,
        () -> UndertowClients.exchange("http://127.0.0.1:" + port, "GET", "/", null, null));
    assertTrue(failure.getMessage().contains("1048576") || failure.getCause() != null);
  }

  private static void assertEqualsText(final String expected, final byte[] actual) {
    assertArrayEquals(expected.getBytes(StandardCharsets.UTF_8), actual);
  }

  private static SSLContext ssl() throws Exception {
    final char[] password = "changeit".toCharArray();
    final KeyStore store = KeyStore.getInstance("PKCS12");
    try (InputStream input = Files.newInputStream(cert())) {
      store.load(input, password);
    }
    final KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    keys.init(store, password);
    final TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    trust.init(store);
    final SSLContext context = SSLContext.getInstance("TLS");
    context.init(keys.getKeyManagers(), trust.getTrustManagers(), null);
    return context;
  }

  private static Path cert() throws Exception {
    final Path path = Path.of("build", "test-cert.p12");
    if (Files.isRegularFile(path)) {
      return path;
    }
    Files.createDirectories(path.getParent());
    final Process process = new ProcessBuilder(
        "keytool",
        "-genkeypair",
        "-alias", "test",
        "-keyalg", "RSA",
        "-keysize", "2048",
        "-storetype", "PKCS12",
        "-keystore", path.toAbsolutePath().toString(),
        "-storepass", "changeit",
        "-keypass", "changeit",
        "-dname", "CN=localhost",
        "-validity", "1",
        "-noprompt")
        .redirectErrorStream(true)
        .start();
    if (process.waitFor() != 0) {
      throw new IllegalStateException(new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
    }
    return path;
  }

  private static int freePort() throws Exception {
    try (ServerSocket socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    }
  }
}
