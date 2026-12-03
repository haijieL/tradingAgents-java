package com.tradingagents.data.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonHttpClientTest {

    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void postJsonSendsPostMethodWithJsonBody() throws Exception {
        AtomicReference<String> method = new AtomicReference<>();
        AtomicReference<String> contentType = new AtomicReference<>();
        AtomicReference<String> requestBody = new AtomicReference<>();
        startServer(exchange -> {
            method.set(exchange.getRequestMethod());
            contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200, "{\"errno\":0,\"data\":{\"ok\":true}}");
        });

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("app", "CailianpressWeb");
        params.put("rn", 5);

        JsonNode json = JsonHttpClient.postJson(url(), params);

        assertThat(method.get()).isEqualTo("POST");
        assertThat(contentType.get()).isEqualTo("application/json");
        assertThat(requestBody.get()).isEqualTo("{\"app\":\"CailianpressWeb\",\"rn\":5}");
        assertThat(json.path("errno").asInt(-1)).isZero();
        assertThat(json.path("data").path("ok").asBoolean()).isTrue();
    }

    @Test
    void postJsonThrowsOnNon200() throws Exception {
        startServer(exchange -> respond(exchange, 404, "{\"error\":\"Not Found\"}"));

        assertThatThrownBy(() -> JsonHttpClient.postJson(url(), Map.of("k", "v")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("HTTP 404");
    }

    @Test
    void getJsonSendsGetMethod() throws Exception {
        AtomicReference<String> method = new AtomicReference<>();
        startServer(exchange -> {
            method.set(exchange.getRequestMethod());
            respond(exchange, 200, "{\"errno\":0}");
        });

        JsonNode json = JsonHttpClient.getJson(url());

        assertThat(method.get()).isEqualTo("GET");
        assertThat(json.path("errno").asInt(-1)).isZero();
    }

    private void startServer(HttpHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", handler);
        server.start();
    }

    private String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
