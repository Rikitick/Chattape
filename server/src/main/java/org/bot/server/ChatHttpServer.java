package org.bot.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.bot.api.dto.ApiError;
import org.bot.api.dto.ApiResponse;
import org.bot.api.dto.ChatNotification;
import org.bot.api.dto.CommandRequest;
import org.bot.api.dto.MessageRequest;
import org.bot.presenter.ChatPresenter;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ChatHttpServer implements AutoCloseable {
    private static final int MAX_REQUEST_BYTES = 1_048_576;

    private final HttpServer server;
    private final ChatPresenter presenter;
    private final NotificationHub notificationHub;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ExecutorService executor = Executors.newCachedThreadPool();

    public ChatHttpServer(InetSocketAddress address, ChatPresenter presenter) throws IOException {
        this(address, presenter, new NotificationHub());
    }

    public ChatHttpServer(InetSocketAddress address, ChatPresenter presenter, NotificationHub notificationHub)
            throws IOException {
        this.server = HttpServer.create(address, 0);
        this.presenter = presenter;
        this.notificationHub = notificationHub;
        server.createContext("/api/", this::handle);
        server.setExecutor(executor);
    }

    public void start() {
        server.start();
    }

    public int getPort() {
        return server.getAddress().getPort();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            if ("GET".equals(exchange.getRequestMethod()) && "/api/health".equals(path)) {
                writeJson(exchange, 200, ApiResponse.message("ok"));
                return;
            }
            if ("GET".equals(exchange.getRequestMethod()) && "/api/notifications".equals(path)) {
                handleNotificationPoll(exchange);
                return;
            }
            if (!"POST".equals(exchange.getRequestMethod())) {
                writeJson(exchange, 405, new ApiError("Method not allowed"));
                return;
            }
            byte[] body = exchange.getRequestBody().readNBytes(MAX_REQUEST_BYTES + 1);
            if (body.length > MAX_REQUEST_BYTES) {
                writeJson(exchange, 413, new ApiError("Request body is too large"));
                return;
            }
            if ("/api/commands".equals(path)) {
                CommandRequest request = objectMapper.readValue(body, CommandRequest.class);
                writeJson(exchange, 200, ApiResponse.message(handleCommand(request)));
                return;
            }
            if ("/api/messages".equals(path)) {
                MessageRequest request = objectMapper.readValue(body, MessageRequest.class);
                ChatPresenter.MessageResult result = presenter.handleMessageWithUpdates(
                        request.userId(), request.senderName(), request.text());
                notificationHub.publish(result.chatId(), result.recipientIds(), result.chatText());
                writeJson(exchange, 200, ApiResponse.message(result.response()));
                return;
            }
            writeJson(exchange, 404, new ApiError("Endpoint not found"));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            writeJson(exchange, 400, new ApiError("Invalid JSON request"));
        } catch (RuntimeException e) {
            writeJson(exchange, 500, new ApiError("Internal server error"));
        } finally {
            exchange.close();
        }
    }

    private void handleNotificationPoll(HttpExchange exchange) throws IOException {
        String query = exchange.getRequestURI().getRawQuery();
        Long userId = parseUserId(query);
        if (userId == null) {
            writeJson(exchange, 400, new ApiError("userId query parameter is required"));
            return;
        }
        try {
            ChatNotification notification = notificationHub.await(userId, Duration.ofSeconds(25));
            if (notification == null) {
                exchange.sendResponseHeaders(204, -1);
            } else {
                writeJson(exchange, 200, notification);
            }
        } catch (InterruptedException e) {
            exchange.sendResponseHeaders(503, -1);
            Thread.currentThread().interrupt();
        }
    }

    private Long parseUserId(String query) {
        if (query == null) {
            return null;
        }
        for (String parameter : query.split("&")) {
            String[] pair = parameter.split("=", 2);
            if (pair.length == 2 && pair[0].equals("userId")) {
                try {
                    return Long.parseLong(pair[1]);
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    private String handleCommand(CommandRequest request) {
        String argument = request.argument() == null ? "" : request.argument();
        return switch (request.command() == null ? "" : request.command()) {
            case "start" -> presenter.handleStart(request.userId());
            case "help" -> presenter.handleHelp();
            case "new" -> presenter.handleNew(request.userId());
            case "skip" -> presenter.handleSkip(request.userId());
            case "my" -> presenter.handleMy(request.userId());
            case "open" -> presenter.handleOpen(request.userId(), argument);
            default -> presenter.handleUnknownCommand();
        };
    }

    private void writeJson(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] response = objectMapper.writeValueAsBytes(body);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, response.length);
        exchange.getResponseBody().write(response);
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}