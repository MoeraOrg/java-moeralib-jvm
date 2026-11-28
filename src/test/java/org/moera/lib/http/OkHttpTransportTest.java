package org.moera.lib.http;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OkHttpTransportTest {

    private HttpServer server;
    private final AtomicInteger requests = new AtomicInteger();

    @TempDir
    Path directory;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/node", exchange -> {
            try (exchange) {
                requests.incrementAndGet();
                exchange.sendResponseHeaders(200, -1);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "localhost"})
    void defaultTransportRejectsLocalNodesBeforeSendingTheRequest(String host) {
        String url = "http://" + host + ":" + server.getAddress().getPort() + "/node";
        var transport = new OkHttpTransport();

        assertThrows(RejectedHttpTargetException.class, () -> transport.call(url, "GET", null, null, null, "text/plain"));
        assertEquals(0, requests.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE"})
    void debugModeSendsRequestMethodBodyAndHeadersAcrossASameOriginRedirect(String method) throws IOException {
        server.createContext("/next", exchange -> redirect(exchange, 307, "/echo"));
        server.createContext("/echo", exchange -> {
            try (exchange) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String auth = exchange.getRequestHeaders().getFirst("Authorization");
                byte[] reply = (exchange.getRequestMethod() + " " + auth + " " + body).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, reply.length);
                exchange.getResponseBody().write(reply);
            }
        });
        var transport = new OkHttpTransport(true);
        try (Response response = transport.call(url("/next"), method, List.of(Header.of("Authorization", "test")),
                "posting", null, "text/plain")) {
            assertEquals(200, response.code());
            assertEquals(method + " test posting", response.body());
        }
    }

    @Test
    void sendsHeadWithoutARequestBodyOrContentType() throws IOException {
        server.createContext("/head", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders("HEAD".equals(exchange.getRequestMethod()) ? 200 : 405, -1);
            }
        });
        try (Response response = new OkHttpTransport(true).call(url("/head"), "HEAD", null, null, null, null)) {
            assertEquals(200, response.code());
        }
    }

    @Test
    void connectsDirectlyWhenTheJvmHasAProxySelector() throws IOException {
        var selections = new AtomicInteger();
        ProxySelector previous = ProxySelector.getDefault();
        try {
            ProxySelector.setDefault(new ProxySelector() {
                @Override
                public List<Proxy> select(URI uri) {
                    selections.incrementAndGet();
                    return List.of(Proxy.NO_PROXY);
                }

                @Override
                public void connectFailed(URI uri, SocketAddress address, IOException failure) {
                    throw new AssertionError(failure);
                }
            });
            try (Response response = new OkHttpTransport(true).call(url("/node"), "GET", null, null, null, null)) {
                assertEquals(200, response.code());
                assertEquals(0, selections.get());
            }
        } finally {
            ProxySelector.setDefault(previous);
        }
    }

    @Test
    void preservesFileUploadsAndResponseStreams() throws IOException {
        server.createContext("/file", exchange -> {
            try (exchange) {
                byte[] bytes = exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().add("Content-Type", exchange.getRequestHeaders().getFirst("Content-Type"));
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        Path file = Files.writeString(directory.resolve("upload.txt"), "file contents");
        var transport = new OkHttpTransport(true);
        try (Response response = transport.call(url("/file"), "POST", null, null, file.toFile(), "text/plain")) {
            assertEquals(Files.size(file), response.contentLength());
            assertEquals("text/plain", response.contentType());
            assertEquals("file contents", new String(response.bodyStream().readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void removesCredentialsOnCrossOriginRedirect() throws IOException {
        server.createContext("/another-origin", exchange ->
            redirect(exchange, 302, url("/headers").replace("127.0.0.1", "localhost")));
        server.createContext("/headers", exchange -> {
            try (exchange) {
                var headers = exchange.getRequestHeaders();
                boolean privateHeaders = headers.containsKey("Authorization") || headers.containsKey("Cookie")
                    || headers.containsKey("Proxy-Authorization");
                exchange.sendResponseHeaders(privateHeaders ? 403 : 200, -1);
            }
        });
        var headers = List.of(Header.of("Authorization", "test"), Header.of("Cookie", "session=test"),
            Header.of("Proxy-Authorization", "test"));
        try (Response response = new OkHttpTransport(true).call(url("/another-origin"), "GET", headers,
                null, null, "text/plain")) {
            assertEquals(200, response.code());
        }
    }

    @Test
    void followsAtMostTenRedirectsPerCallEvenInDebugMode() throws IOException {
        server.createContext("/count/", exchange -> {
            int count = Integer.parseInt(exchange.getRequestURI().getPath().substring("/count/".length()));
            redirect(exchange, 302, count == 1 ? "/node" : "/count/" + (count - 1));
        });
        var transport = new OkHttpTransport(true);
        try (Response response = transport.call(url("/count/10"), "GET", null, null, null, "text/plain")) {
            assertEquals(200, response.code());
        }
        assertThrows(RejectedHttpTargetException.class,
            () -> transport.call(url("/count/11"), "GET", null, null, null, "text/plain"));
        assertEquals(1, requests.get());
    }

    @Test
    void returnsARedirectResponseWithNoLocation() throws IOException {
        server.createContext("/choices", exchange -> {
            try (exchange) {
                byte[] choices = "Available representations".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(300, choices.length);
                exchange.getResponseBody().write(choices);
            }
        });
        try (Response response = new OkHttpTransport(true).call(url("/choices"), "GET", null, null, null, null)) {
            assertEquals(300, response.code());
            assertEquals("Available representations", response.body());
        }
    }

    @Test
    void rejectsCredentialsInInitialAndRedirectUrlsEvenInDebugMode() {
        String target = url("/node").replace("http://", "http://user@");
        server.createContext("/next", exchange -> redirect(exchange, 302, target));
        var transport = new OkHttpTransport(true);

        assertThrows(RejectedHttpTargetException.class, () -> transport.call(target, "GET", null, null, null, "text/plain"));
        assertThrows(RejectedHttpTargetException.class,
            () -> transport.call(url("/next"), "GET", null, null, null, "text/plain"));
        assertEquals(0, requests.get());
    }

    @Test
    void rejectsMalformedNumericHostsInInitialAndRedirectUrls() {
        String target = "http://999.999.999.999/node";
        server.createContext("/next", exchange -> redirect(exchange, 302, target));
        var transport = new OkHttpTransport(true);

        assertThrows(RejectedHttpTargetException.class, () -> transport.call(target, "GET", null, null, null, null));
        assertThrows(RejectedHttpTargetException.class,
            () -> transport.call(url("/next"), "GET", null, null, null, null));
    }

    @Test
    void acceptsAbbreviatedIpv4Literals() throws IOException {
        String target = url("/node").replace("127.0.0.1", "127.1");
        try (Response response = new OkHttpTransport(true).call(target, "GET", null, null, null, null)) {
            assertEquals(200, response.code());
        }
    }

    private String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    private static void redirect(HttpExchange exchange, int status, String location) throws IOException {
        try (exchange) {
            exchange.getResponseHeaders().add("Location", location);
            exchange.sendResponseHeaders(status, -1);
        }
    }

}
