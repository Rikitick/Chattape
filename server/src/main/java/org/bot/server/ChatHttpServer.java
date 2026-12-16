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
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public class ChatHttpServer implements AutoCloseable {
    private static final int MAX_REQUEST_BYTES = 1_048_576;
    private static final int HTTP_BACKLOG = 128;
    private static final int RESERVED_HTTP_WORKERS = 4;

    private final HttpServer server;
    private final ChatPresenter presenter;
    private final NotificationHub notificationHub;
    private final ChatCommandDispatcher commandDispatcher;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Semaphore requestSlots;
    private final ThreadPoolExecutor httpExecutor;
    private final ThreadPoolExecutor pollExecutor;

    public ChatHttpServer(InetSocketAddress address, ChatPresenter presenter) throws IOException {
        this(address, presenter, new NotificationHub());
    }

    public ChatHttpServer(InetSocketAddress address, ChatPresenter presenter, NotificationHub notificationHub)
            throws IOException {
        this(address, presenter, notificationHub,
                Integer.getInteger("chattape.http.concurrentRequests", 16),
                Integer.getInteger("chattape.http.concurrentPolls", 128));
    }

    ChatHttpServer(InetSocketAddress address, ChatPresenter presenter, NotificationHub notificationHub,
                   int requestLimit, int pollLimit) throws IOException {
        if (requestLimit < 1 || requestLimit > Integer.MAX_VALUE - RESERVED_HTTP_WORKERS || pollLimit < 1) {
            throw new IllegalArgumentException("HTTP request and notification poll limits must be positive");
        }
        this.server = HttpServer.create(address, HTTP_BACKLOG);
        this.presenter = presenter;
        this.notificationHub = notificationHub;
        this.commandDispatcher = new ChatCommandDispatcher(presenter);
        requestSlots = new Semaphore(requestLimit);
        int httpWorkers = requestLimit + RESERVED_HTTP_WORKERS;
        httpExecutor = new ThreadPoolExecutor(httpWorkers, httpWorkers, 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(HTTP_BACKLOG));
        pollExecutor = new ThreadPoolExecutor(0, pollLimit, 30, TimeUnit.SECONDS, new SynchronousQueue<>());
        server.createContext("/api/", this::dispatch);
        server.setExecutor(httpExecutor);
    }

    public void start() {
        server.start();
    }

    public int getPort() {
        return server.getAddress().getPort();
    }

    private void dispatch(HttpExchange exchange) throws IOException {
        boolean pollDispatched = false;
        try {
            String path = exchange.getRequestURI().getPath();
            if ("GET".equals(exchange.getRequestMethod()) && "/api/health".equals(path)) {
                writeJson(exchange, 200, ApiResponse.message("ok"));
                return;
            }
            if ("GET".equals(exchange.getRequestMethod()) && "/api/notifications".equals(path)) {
                Long userId = parseUserId(exchange.getRequestURI().getRawQuery());
                if (userId == null) {
                    writeJson(exchange, 400, new ApiError("userId query parameter is required"));
                    return;
                }
                pollExecutor.execute(() -> handleNotificationPoll(exchange, userId));
                pollDispatched = true;
                return;
            }
            if (!requestSlots.tryAcquire()) {
                writeUnavailable(exchange);
                return;
            }
            try {
                handleRequest(exchange, path);
            } finally {
                requestSlots.release();
            }
        } catch (RejectedExecutionException e) {
            writeUnavailable(exchange);
        } finally {
            if (!pollDispatched) {
                exchange.close();
            }
        }
    }

    private void handleRequest(HttpExchange exchange, String path) throws IOException {
        try {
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
        }
    }

    private void handleNotificationPoll(HttpExchange exchange, long userId) {
        boolean interrupted = false;
        try {
            ChatNotification notification;
            try {
                notification = notificationHub.await(userId, Duration.ofSeconds(25));
            } catch (InterruptedException e) {
                interrupted = true;
                writeUnavailable(exchange);
                return;
            } catch (RuntimeException e) {
                writeJson(exchange, 500, new ApiError("Internal server error"));
                return;
            }
            if (notification == null) {
                exchange.sendResponseHeaders(204, -1);
            } else {
                writeJson(exchange, 200, notification);
            }
        } catch (IOException ignored) {
            // Клиент мог закрыть соединение во время ожидания.
        } finally {
            exchange.close();
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void writeUnavailable(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().set("Retry-After", "1");
        exchange.getResponseHeaders().set("Connection", "close");
        writeJson(exchange, 503, new ApiError("Server temporarily unavailable"));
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
        return commandDispatcher.dispatch(request);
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
        httpExecutor.shutdownNow();
        pollExecutor.shutdownNow();
    }
}
