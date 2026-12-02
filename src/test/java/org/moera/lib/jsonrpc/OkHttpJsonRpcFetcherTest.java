package org.moera.lib.jsonrpc;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.moera.lib.naming.MoeraNaming;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;

class OkHttpJsonRpcFetcherTest {

    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void exchangesNamingParametersAndDecodesTheResult() throws IOException {
        var requestBody = new AtomicReference<String>();
        var fetcher = startServer(exchange -> {
            try (exchange) {
                requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                reply(exchange, """
                    {"jsonrpc":"2.0","id":1,"result":{"name":"example","generation":0,
                    "nodeUri":"https://example.org","signingKey":"AAEC"},"traceId":"example-request"}
                    """);
            }
        });

        var nameInfo = new MoeraNaming(fetcher).getCurrent("example", 0);

        var mapper = new ObjectMapper();
        JsonNode sent = mapper.readTree(requestBody.get());
        assertEquals("getCurrent", sent.path("method").asText());
        assertEquals(mapper.readTree("""
            ["example",0]
            """), sent.path("params"));
        assertEquals("https://example.org", nameInfo.getNodeUri());
        assertArrayEquals(new byte[]{0, 1, 2}, nameInfo.getSigningKey());
    }

    @Test
    void classifiesMalformedResponseAsAJsonRpcError() throws IOException {
        var fetcher = startServer(exchange -> {
            try (exchange) {
                reply(exchange, "{");
            }
        });

        assertThrowsExactly(JsonRpcException.class, () -> fetcher.apply(new JsonRpcRequest()));
    }

    @Test
    void classifiesTruncatedResponseAsAConnectionError() throws IOException {
        var fetcher = startServer(exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("Connection", "close");
                exchange.sendResponseHeaders(200, 50);
                exchange.getResponseBody().write('{');
            }
        });

        assertThrows(JsonRpcConnectionException.class, () -> fetcher.apply(new JsonRpcRequest()));
    }

    private OkHttpJsonRpcFetcher startServer(HttpHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/moera-naming", handler);
        server.start();
        return new OkHttpJsonRpcFetcher("http://127.0.0.1:" + server.getAddress().getPort() + "/moera-naming");
    }

    private static void reply(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

}
