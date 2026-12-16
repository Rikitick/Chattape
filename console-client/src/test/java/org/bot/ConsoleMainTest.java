package org.bot;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleMainTest {
    private final java.io.InputStream originalInput = System.in;
    private final PrintStream originalOutput = System.out;
    private HttpServer server;

    @AfterEach
    void tearDown() {
        System.setIn(originalInput);
        System.setOut(originalOutput);
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void mainUsesProvidedSettingsToCallTheServer() throws Exception {
        List<String> requests = new ArrayList<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/notifications", exchange -> {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.createContext("/api/commands", exchange -> {
            requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, "{\"message\":\"help response\"}");
        });
        server.createContext("/api/messages", exchange -> {
            requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, "{\"message\":\"message response\"}");
        });
        server.start();

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        System.setIn(new ByteArrayInputStream("/help\nhello\n/exit\n".getBytes(StandardCharsets.UTF_8)));
        System.setOut(new PrintStream(output, true, StandardCharsets.UTF_8));

        ConsoleMain.main(new String[]{
                "http://127.0.0.1:" + server.getAddress().getPort(), "55", "tester"
        });

        assertEquals(2, requests.size());
        assertTrue(requests.get(0).contains("\"userId\":55"));
        assertTrue(requests.get(0).contains("\"command\":\"help\""));
        assertTrue(requests.get(1).contains("\"senderName\":\"tester\""));
        assertTrue(requests.get(1).contains("\"text\":\"hello\""));
        assertTrue(output.toString(StandardCharsets.UTF_8).contains("message response"));
    }

    @Test
    void argumentAndValueUseDefaultsForMissingOrBlankInput() {
        assertEquals("value", ConsoleMain.argument(new String[]{"value"}, 0));
        assertEquals(null, ConsoleMain.argument(new String[]{}, 0));
        assertEquals("fallback", ConsoleMain.value(null, "fallback"));
        assertEquals("fallback", ConsoleMain.value("  ", "fallback"));
        assertEquals("configured", ConsoleMain.value("configured", "fallback"));
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, String body) throws java.io.IOException {
        byte[] response = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }
}