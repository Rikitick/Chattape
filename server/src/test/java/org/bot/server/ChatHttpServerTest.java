package org.bot.server;

import org.bot.api.client.ChatApiClient;
import org.bot.api.dto.ApiResponse;
import org.bot.api.dto.ChatNotification;
import org.bot.model.MessageEntity;
import org.bot.presenter.ChatPresenter;
import org.bot.repository.InMemoryChatRepository;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatHttpServerTest {
    private InMemoryChatRepository repository;
    private ChatHttpServer server;
    private ChatApiClient client;
    private NotificationHub notificationHub;

    @BeforeEach
    void setUp() throws Exception {
        repository = new InMemoryChatRepository();
        notificationHub = new NotificationHub();
        startServer(new ChatPresenter(repository), notificationHub);
    }

    @AfterEach
    void tearDown() {
        server.close();
        repository.close();
    }

    @Test
    void commandAndMessageTravelThroughHttpApi() throws Exception {
        ApiResponse created = client.command(41, "new", "");
        assertTrue(created.message().contains("Новая цепочка готова"));

        ApiResponse saved = client.sendMessage(41, "alice", "Привет");

        assertTrue(saved.message().contains("ответ добавлен в цепочку"));
        assertEquals(1, repository.getAllMessages().size());
    }

    @Test
    void serverMasksProfanityInStoredMessagesAndAllChatResponses() throws Exception {
        int chatId = repository.createChat();
        repository.addMessage(new MessageEntity(chatId, 41, "Иван", "Вот блин!"));

        ApiResponse started = client.command(42, "start", "");
        assertTrue(started.message().contains("Вот ****!"));
        assertFalse(started.message().contains("хуйня"));

        ApiResponse saved = client.sendMessage(42, "alice", "БЛИН\nСтрахуй; class, ёж 🦔.");
        String masked = "****\nСтрахуй; class, ёж 🦔.";
        assertEquals(masked, repository.getAllMessages().get(1).getText());
        assertTrue(saved.message().contains(masked));

        String notification = client.awaitNotification(41).orElseThrow().text();
        assertTrue(notification.contains(masked));
        assertTrue(notification.contains("Вот ****!"));

        String history = client.command(41, "open", Integer.toString(chatId)).message();
        assertTrue(history.contains(masked));
        assertTrue(history.contains("Вот ****!"));
        assertFalse(history.contains("блин"));
    }

    @Test
    void serverNotifiesEveryPreviousParticipantAfterNewMessage() throws Exception {
        client.command(-1, "new", "");
        client.sendMessage(-1, "console_user", "Привет");
        client.command(2, "start", "");
        client.sendMessage(2, "bob", "Ответ");
        ChatNotification firstNotification = client.awaitNotification(-1).orElseThrow();
        assertTrue(firstNotification.text().contains("Ответ"));
        assertFalse(firstNotification.text().contains("bob"));
        client.command(3, "start", "");

        ApiResponse response = client.sendMessage(3, "carol", "Продолжение");

        assertTrue(response.message().contains("ответ добавлен в цепочку"));
        ChatNotification consoleNotification = client.awaitNotification(-1).orElseThrow();
        ChatNotification bobNotification = client.awaitNotification(2).orElseThrow();
        assertTrue(consoleNotification.text().startsWith("В чате №1 появилось новое сообщение:"));
        assertTrue(bobNotification.text().startsWith("В чате №1 появилось новое сообщение:"));
        assertTrue(consoleNotification.text().contains("Продолжение"), consoleNotification.text());
        assertTrue(bobNotification.text().contains("Продолжение"), bobNotification.text());
        assertFalse(consoleNotification.text().contains("carol"));
        assertFalse(bobNotification.text().contains("carol"));
    }

    @Test
    void healthAndUnknownRoutesReturnExpectedStatuses() throws Exception {
        assertEquals(200, get("/api/health").statusCode());
        assertEquals(405, get("/api/commands").statusCode());
        assertEquals(405, request("PUT", "/api/notifications?userId=1", "").statusCode());
        assertEquals(404, post("/api/unknown", "{}").statusCode());
    }

    @Test
    void invalidJsonAndOversizedBodyReturnClientErrors() throws Exception {
        HttpResult invalidJson = post("/api/commands", "{");
        assertEquals(400, invalidJson.statusCode());
        assertTrue(invalidJson.body().contains("Invalid JSON"));

        String oversized = "x".repeat(1_048_577);
        HttpResult tooLarge = post("/api/commands", oversized);
        assertEquals(413, tooLarge.statusCode());
        assertTrue(tooLarge.body().contains("too large"));
    }

    @Test
    void routesEveryCommandAndHandlesNullCommandAndArgument() throws Exception {
        assertTrue(command(41, "help", null).body().contains("Как пользоваться"));
        assertTrue(command(41, "new", null).body().contains("Новая цепочка готова"));
        assertTrue(post("/api/messages", "{\"userId\":41,\"senderName\":\"alice\",\"text\":\"first\"}")
                .body().contains("ответ добавлен в цепочку"));
        assertTrue(command(41, "my", null).body().contains("Ваши чаты"));
        String openedChat = command(41, "open", "1").body();
        assertTrue(openedChat.contains("first"));
        assertTrue(openedChat.contains("Ваше имя в этой цепочке: "));
        assertFalse(openedChat.contains("alice"));
        assertTrue(command(41, "rename", null).body().contains("распознать действие"));
        assertTrue(command(41, "mode", null).body().contains("распознать действие"));
        assertTrue(command(41, "open", null).body().contains("Использование"));
        assertTrue(command(42, "skip", null).body().contains("Ищем другую цепочку"));
        assertTrue(command(43, "not-a-command", null).body().contains("распознать действие"));
        assertTrue(post("/api/commands", "{\"userId\":1,\"command\":null,\"argument\":null}")
                .body().contains("распознать действие"));
    }

    @Test
    void notificationPollValidatesUserIdAndReturnsEmptyOrQueuedNotification() throws Exception {
        server.close();
        notificationHub = new NotificationHub() {
            @Override
            public ChatNotification await(long userId, Duration timeout) throws InterruptedException {
                if (userId == 6) {
                    return null;
                }
                return super.await(userId, timeout);
            }
        };
        startServer(new ChatPresenter(repository), notificationHub);

        assertEquals(400, get("/api/notifications").statusCode());
        assertEquals(400, get("/api/notifications?other=1").statusCode());
        assertEquals(400, get("/api/notifications?userId=invalid").statusCode());
        assertEquals(400, get("/api/notifications?userId").statusCode());

        assertEquals(204, get("/api/notifications?userId=6").statusCode());
        notificationHub.publish(12, List.of(7L), "update");
        HttpResult queued = get("/api/notifications?other=1&userId=7");
        assertEquals(200, queued.statusCode());
        assertTrue(queued.body().contains("В чате №12"));
    }

    @Test
    void interruptedNotificationPollReturnsServiceUnavailable() throws Exception {
        server.close();
        NotificationHub interruptedHub = new NotificationHub() {
            @Override
            public ChatNotification await(long userId, java.time.Duration timeout) throws InterruptedException {
                throw new InterruptedException("test interrupt");
            }
        };
        startServer(new ChatPresenter(repository), interruptedHub);

        assertEquals(503, get("/api/notifications?userId=8").statusCode());
    }

    @Test
    void saturatedNotificationWorkersLeaveCommandsAndHealthAvailable() throws Exception {
        server.close();
        CountDownLatch pollStarted = new CountDownLatch(1);
        NotificationHub hub = new NotificationHub() {
            @Override
            public ChatNotification await(long userId, Duration timeout) throws InterruptedException {
                pollStarted.countDown();
                return super.await(userId, timeout);
            }
        };
        server = new ChatHttpServer(new InetSocketAddress("127.0.0.1", 0), new ChatPresenter(repository), hub, 1, 1);
        server.start();

        ExecutorService callers = Executors.newSingleThreadExecutor();
        try {
            Future<HttpResult> waitingPoll = callers.submit(() -> get("/api/notifications?userId=1"));
            assertTrue(pollStarted.await(5, TimeUnit.SECONDS));

            HttpResult overloaded = get("/api/notifications?userId=2");
            assertEquals(503, overloaded.statusCode());
            assertEquals("1", overloaded.headers().firstValue("Retry-After").orElseThrow());
            assertEquals(200, get("/api/health").statusCode());
            assertEquals(200, command(1, "help", "").statusCode());

            hub.publish(12, List.of(1L), "update");
            HttpResult delivered = waitingPoll.get(5, TimeUnit.SECONDS);
            assertEquals(200, delivered.statusCode());
            assertTrue(delivered.body().contains("update"));
        } finally {
            callers.shutdownNow();
        }
    }

    @Test
    void saturatedCommandWorkersRejectExcessMessagesBeforeSaving() throws Exception {
        server.close();
        CountDownLatch commandStarted = new CountDownLatch(1);
        CountDownLatch releaseCommand = new CountDownLatch(1);
        ChatPresenter slowPresenter = new ChatPresenter(repository) {
            @Override
            public String handleHelp() {
                commandStarted.countDown();
                try {
                    if (!releaseCommand.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Timed out waiting to release command");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                return super.handleHelp();
            }
        };
        slowPresenter.handleNew(1);
        server = new ChatHttpServer(new InetSocketAddress("127.0.0.1", 0), slowPresenter, notificationHub, 1, 1);
        server.start();

        ExecutorService callers = Executors.newSingleThreadExecutor();
        try {
            Future<HttpResult> waitingCommand = callers.submit(() -> command(1, "help", ""));
            assertTrue(commandStarted.await(5, TimeUnit.SECONDS));

            HttpResult overloaded = post("/api/messages", "{\"userId\":1,\"text\":\"message\"}");
            assertEquals(503, overloaded.statusCode());
            assertEquals("1", overloaded.headers().firstValue("Retry-After").orElseThrow());
            assertTrue(repository.getAllMessages().isEmpty());
            assertEquals(200, get("/api/health").statusCode());

            releaseCommand.countDown();
            assertEquals(200, waitingCommand.get(5, TimeUnit.SECONDS).statusCode());
        } finally {
            releaseCommand.countDown();
            callers.shutdownNow();
        }
    }

    @Test
    void presenterRuntimeFailureReturnsInternalServerError() throws Exception {
        server.close();
        ChatPresenter failingPresenter = new ChatPresenter(repository) {
            @Override
            public String handleHelp() {
                throw new IllegalStateException("test failure");
            }
        };
        startServer(failingPresenter, notificationHub);

        HttpResult response = command(1, "help", null);
        assertEquals(500, response.statusCode());
        assertTrue(response.body().contains("Internal server error"));
    }

    private void startServer(ChatPresenter presenter, NotificationHub hub) throws IOException {
        server = new ChatHttpServer(new InetSocketAddress("127.0.0.1", 0), presenter, hub);
        server.start();
        client = new ChatApiClient("http://127.0.0.1:" + server.getPort());
    }

    private HttpResult command(long userId, String command, String argument) throws Exception {
        String json = "{\"userId\":" + userId + ",\"command\":" + jsonValue(command)
                + ",\"argument\":" + jsonValue(argument) + "}";
        return post("/api/commands", json);
    }

    private HttpResult get(String path) throws Exception {
        return request("GET", path, null);
    }

    private HttpResult post(String path, String body) throws Exception {
        return request("POST", path, body);
    }

    private HttpResult request(String method, String path, String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + server.getPort() + path))
                .timeout(Duration.ofSeconds(5));
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(body));
        }
        HttpResponse<String> response = HttpClient.newHttpClient().send(
                builder.build(), HttpResponse.BodyHandlers.ofString());
        return new HttpResult(response.statusCode(), response.body(), response.headers());
    }

    private static String jsonValue(String value) {
        if (value == null) {
            return "null";
        }
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private record HttpResult(int statusCode, String body, HttpHeaders headers) {
    }
}