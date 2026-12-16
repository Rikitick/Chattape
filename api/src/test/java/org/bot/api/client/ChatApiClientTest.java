package org.bot.api.client;

import com.sun.net.httpserver.HttpServer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatApiClientTest {
    private HttpServer server;
    private ChatApiClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/commands", exchange -> {
            String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (request.contains("\"command\":\"error\"")) {
                respond(exchange, 400, "{\"error\":\"bad request\"}");
            } else {
                respond(exchange, 200, "{\"message\":\"ok\"}");
            }
        });
        server.createContext("/api/messages", exchange -> respond(exchange, 200, "{\"message\":\"saved\"}"));
        server.createContext("/api/notifications", exchange -> {
            if (exchange.getRequestURI().getQuery().endsWith("=0")) {
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            } else if (exchange.getRequestURI().getQuery().endsWith("=404")) {
                respond(exchange, 404, "{\"error\":\"user not found\"}");
            } else {
                respond(exchange, 200, "{\"text\":\"chat update\"}");
            }
        });
        server.start();
        client = new ChatApiClient("http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void sendsCommandsAndMessages() throws Exception {
        assertEquals("ok", client.command(1, "help", "").message());
        assertEquals("saved", client.sendMessage(1, "alice", "hello").message());

        ChatApiClient trailingSlashClient = new ChatApiClient(
            "http://127.0.0.1:" + server.getAddress().getPort() + "/");
        assertEquals("ok", trailingSlashClient.command(1, "help", "").message());
    }

    @Test
    void pollsForNotificationAndHandlesEmptyPoll() throws Exception {
        assertEquals("chat update", client.awaitNotification(1).orElseThrow().text());
        assertFalse(client.awaitNotification(0).isPresent());
    }

    @Test
    void reportsNotificationPollingHttpErrors() {
        IOException error = assertThrows(IOException.class, () -> client.awaitNotification(404));

        assertTrue(error.getMessage().contains("HTTP 404"));
        assertTrue(error.getMessage().contains("user not found"));
    }

    @Test
    void reportsHttpErrorPayload() {
        IOException error = assertThrows(IOException.class, () -> client.command(1, "error", ""));

        assertTrue(error.getMessage().contains("bad request"));
    }

    @Test
    void rejectsInformationalStatusForNotificationPolling() {
        ChatApiClient informationalClient = clientWithStatus(199);

        IOException error = assertThrows(IOException.class, () -> informationalClient.awaitNotification(1));

        assertTrue(error.getMessage().contains("HTTP 199"));
    }

    @Test
    void rejectsInformationalStatusForPostRequests() {
        ChatApiClient informationalClient = clientWithStatus(199);

        IOException error = assertThrows(IOException.class, () -> informationalClient.command(1, "help", ""));

        assertTrue(error.getMessage().contains("HTTP 199"));
    }

    private static ChatApiClient clientWithStatus(int status) {
        HttpClient httpClient = new FixedResponseHttpClient(status,
                "{\"error\":\"informational response\"}".getBytes(StandardCharsets.UTF_8));
        return new ChatApiClient(URI.create("http://localhost/"), httpClient, new ObjectMapper());
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String body)
            throws IOException {
        byte[] response = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }

    private static final class FixedResponseHttpClient extends HttpClient {
        private final int status;
        private final byte[] body;

        private FixedResponseHttpClient(int status, byte[] body) {
            this.status = status;
            this.body = body;
        }

        @Override
        public Optional<CookieHandler> cookieHandler() {
            return Optional.empty();
        }

        @Override
        public Optional<Duration> connectTimeout() {
            return Optional.empty();
        }

        @Override
        public Redirect followRedirects() {
            return Redirect.NEVER;
        }

        @Override
        public Optional<ProxySelector> proxy() {
            return Optional.empty();
        }

        @Override
        public SSLContext sslContext() {
            return null;
        }

        @Override
        public SSLParameters sslParameters() {
            return new SSLParameters();
        }

        @Override
        public Optional<Authenticator> authenticator() {
            return Optional.empty();
        }

        @Override
        public Version version() {
            return Version.HTTP_1_1;
        }

        @Override
        public Optional<Executor> executor() {
            return Optional.empty();
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> bodyHandler) {
            HttpResponse<byte[]> response = new HttpResponse<>() {
                @Override
                public int statusCode() {
                    return status;
                }

                @Override
                public HttpRequest request() {
                    return request;
                }

                @Override
                public Optional<HttpResponse<byte[]>> previousResponse() {
                    return Optional.empty();
                }

                @Override
                public HttpHeaders headers() {
                    return HttpHeaders.of(Map.of(), (name, value) -> true);
                }

                @Override
                public byte[] body() {
                    return body;
                }

                @Override
                public Optional<SSLSession> sslSession() {
                    return Optional.empty();
                }

                @Override
                public URI uri() {
                    return request.uri();
                }

                @Override
                public Version version() {
                    return Version.HTTP_1_1;
                }
            };
            return (HttpResponse<T>) response;
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(
                HttpRequest request, HttpResponse.BodyHandler<T> bodyHandler) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(
                HttpRequest request, HttpResponse.BodyHandler<T> bodyHandler,
                HttpResponse.PushPromiseHandler<T> pushPromiseHandler) {
            throw new UnsupportedOperationException();
        }
    }
}