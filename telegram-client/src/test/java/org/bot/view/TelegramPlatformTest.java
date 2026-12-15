package org.bot.view;

import com.sun.net.httpserver.HttpServer;
import org.bot.api.client.ChatApiClient;
import org.bot.api.dto.ApiResponse;
import org.bot.api.dto.ChatNotification;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.longpolling.interfaces.LongPollingUpdateConsumer;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TelegramPlatformTest {
    private HttpServer apiServer;
    private final List<SendMessage> sent = new CopyOnWriteArrayList<>();
    private final List<String> recordedCommands = new ArrayList<>();
    private final List<String> recordedMessages = new ArrayList<>();
    private TelegramPlatform platform;

    @BeforeEach
    void setUp() throws Exception {
        apiServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        apiServer.createContext("/api/commands", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            byte[] response = "{\"message\":\"server command response\"}"
                    .getBytes(StandardCharsets.UTF_8);
            recordedCommands.add(body);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        apiServer.createContext("/api/messages", exchange -> {
            recordedMessages.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{\"message\":\"Message saved\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        apiServer.start();

        TelegramClient telegramClient = mock(TelegramClient.class);
        when(telegramClient.execute(any(SendMessage.class))).thenAnswer(invocation -> {
            sent.add(invocation.getArgument(0));
            return null;
        });
        platform = new TelegramPlatform(
                new ChatApiClient("http://127.0.0.1:" + apiServer.getAddress().getPort()),
                "test-token", telegramClient);
    }

    @AfterEach
    void tearDown() {
        apiServer.stop(0);
    }

    @Test
    void telegramCommandsAreForwardedToServerAndResponseIsReturned() {
        platform.consume(update(73, "/help"));

        assertEquals(1, sent.size());
        assertEquals("73", sent.get(0).getChatId());
        assertEquals("server command response", sent.get(0).getText());
    }

    @Test
    void telegramRepliesIncludeCommandKeyboard() {
        platform.consume(update(73, "/help"));

        assertTrue(sent.get(0).getReplyMarkup() instanceof ReplyKeyboardMarkup);
        ReplyKeyboardMarkup keyboard = (ReplyKeyboardMarkup) sent.get(0).getReplyMarkup();
        List<String> buttonTexts = new ArrayList<>();
        for (KeyboardRow row : keyboard.getKeyboard()) {
            for (KeyboardButton button : row) {
                buttonTexts.add(button.getText());
            }
        }

        assertEquals(2, keyboard.getKeyboard().size());
        assertEquals(List.of("🎲 Найти чат", "✍️ Новая цепочка", "⏭ Другая цепочка",
                "💬 Мои чаты"), buttonTexts);
    }

    @Test
    void mainMenuButtonsDispatchTheirConfiguredCommands() {
        platform.consume(update(73, "🎲 Найти чат"));
        platform.consume(update(73, "✍️ Новая цепочка"));
        platform.consume(update(73, "⏭ Другая цепочка"));
        platform.consume(update(73, "💬 Мои чаты"));

        assertEquals(4, recordedCommands.size());
        assertTrue(recordedCommands.get(0).contains("\"command\":\"start\""));
        assertTrue(recordedCommands.get(1).contains("\"command\":\"new\""));
        assertTrue(recordedCommands.get(2).contains("\"command\":\"skip\""));
        assertTrue(recordedCommands.get(3).contains("\"command\":\"my\""));
    }

    @Test
    void commandCallbackIsResolvedFromTheSharedCommandCatalog() throws Exception {
        List<String> commands = new ArrayList<>();
        ChatApiClient apiClient = new FakeApiClient() {
            @Override
            public ApiResponse command(long userId, String command, String argument) {
                commands.add(command + ":" + argument);
                return ApiResponse.message("Callback response");
            }
        };
        TelegramPlatform callbackPlatform = testPlatform(apiClient, successfulTelegramClient());

        callbackPlatform.consume(callbackUpdate(73, 73, "cmd:help"));

        assertEquals(List.of("help:"), commands);
        assertEquals("Callback response", sent.get(0).getText());
    }

    @Test
    void myChatsHaveInlineButtonsThatOpenSelectedChat() throws Exception {
        List<String> commands = new ArrayList<>();
        ChatApiClient apiClient = new FakeApiClient() {
            @Override
            public ApiResponse command(long userId, String command, String argument) {
                commands.add(command + ":" + argument);
                return ApiResponse.message(command.equals("my")
                        ? "Ваши чаты:\n  /open 7\n  /open 12 (заполнен)"
                        : "Открыт чат " + argument);
            }
        };
        TelegramPlatform chatPlatform = testPlatform(apiClient, successfulTelegramClient());

        chatPlatform.consume(update(73, "/my"));

        assertTrue(sent.get(0).getReplyMarkup() instanceof InlineKeyboardMarkup);
        InlineKeyboardMarkup keyboard = (InlineKeyboardMarkup) sent.get(0).getReplyMarkup();
        List<String> callbackData = keyboard.getKeyboard().stream()
                .flatMap(List::stream)
                .map(InlineKeyboardButton::getCallbackData)
                .toList();
        assertEquals(List.of("open:7", "open:12"), callbackData);

        chatPlatform.consume(callbackUpdate(73, 73, "open:12"));

        assertEquals(List.of("my:", "open:12"), commands);
        assertEquals("Открыт чат 12", sent.get(1).getText());
    }

    @Test
    void messageResponseIsDisplayedWithoutClientSideFanout() {
        platform.consume(update(73, 1400, "reply"));

        assertEquals(1, sent.size());
        assertEquals("1400", sent.get(0).getChatId());
        assertEquals("Message saved", sent.get(0).getText());
        assertTrue(recordedMessages.get(0).contains("\"senderName\":\"Участник\""));
        assertFalse(recordedMessages.get(0).contains("tester"));
    }

    @Test
    void commandWithoutArgumentAndCommandWithArgumentAreForwarded() {
        platform.consume(update(73, "/help"));
        platform.consume(update(73, "/open 12"));

        assertEquals(2, recordedCommands.size());
        assertTrue(recordedCommands.get(0).contains("\"command\":\"help\""));
        assertTrue(recordedCommands.get(0).contains("\"argument\":\"\""));
        assertTrue(recordedCommands.get(1).contains("\"command\":\"open\""));
        assertTrue(recordedCommands.get(1).contains("\"argument\":\"12\""));
    }

    @Test
    void ignoresUpdatesWithoutMessageOrText() {
        platform.consume(new Update());
        Message nonTextMessage = Message.builder()
                .messageId(1)
                .from(user(73, "tester", "Tester", null))
                .date(1)
                .chat(Chat.builder().id(73L).type("private").build())
                .build();
        Update update = new Update();
        update.setMessage(nonTextMessage);
        platform.consume(update);

        assertTrue(sent.isEmpty());
        assertTrue(recordedCommands.isEmpty());
        assertTrue(recordedMessages.isEmpty());
    }

    @Test
    void senderNameUsesUsernameFullNameFirstNameOrUserIdFallbacks() {
        assertEquals("nick", platform.getSenderName(user(73, "nick", "Tester", "Person")));
        assertEquals("Tester Person", platform.getSenderName(user(73, " ", "Tester", "Person")));
        assertEquals("Tester", platform.getSenderName(user(73, "", "Tester", " ")));
        assertEquals("Tester", platform.getSenderName(user(73, null, "Tester", null)));
        assertEquals("73", platform.getSenderName(user(73, null, null, null)));

        User missingFirstName = new User(74L, "", false) {
            @Override
            public String getFirstName() {
                return null;
            }
        };
        assertEquals("74", platform.getSenderName(missingFirstName));
    }

    @Test
    void defaultConstructorCreatesTelegramTransportWithoutStartingIt() {
        TelegramPlatform defaultPlatform = new TelegramPlatform(new FakeApiClient(), "test-token");

        assertEquals("Tester", defaultPlatform.getSenderName(user(73, null, "Tester", null)));
        defaultPlatform.stop();
    }

    @Test
    void commandHttpFailureSendsFriendlyError() throws Exception {
        ChatApiClient apiClient = new FakeApiClient() {
            @Override
            public ApiResponse command(long userId, String command, String argument) throws IOException {
                throw new IOException("server unavailable");
            }
        };
        TelegramPlatform failingPlatform = testPlatform(apiClient, successfulTelegramClient());

        failingPlatform.consume(update(73, "/help"));

        assertEquals(1, sent.size());
        assertTrue(sent.get(0).getText().contains("связаться с сервером"));
    }

    @Test
    void interruptedCommandRestoresInterruptAndSendsFriendlyError() throws Exception {
        ChatApiClient apiClient = new FakeApiClient() {
            @Override
            public ApiResponse command(long userId, String command, String argument) throws InterruptedException {
                throw new InterruptedException("cancelled");
            }
        };
        TelegramPlatform interruptedPlatform = testPlatform(apiClient, successfulTelegramClient());

        interruptedPlatform.consume(update(73, "/help"));

        assertTrue(Thread.currentThread().isInterrupted());
        Thread.interrupted();
        assertTrue(sent.get(0).getText().contains("Запрос прерван"));
    }

    @Test
    void telegramSendFailureIsWrapped() throws Exception {
        TelegramClient failingTelegramClient = mock(TelegramClient.class);
        when(failingTelegramClient.execute(any(SendMessage.class)))
                .thenThrow(new TelegramApiException("telegram unavailable"));
        TelegramPlatform failingPlatform = testPlatform(new FakeApiClient(), failingTelegramClient);

        assertThrows(IllegalStateException.class, () -> failingPlatform.consume(update(73, "/help")));
    }

    @Test
    void startsRegistersAndStopsInjectedBotApplication() throws Exception {
        RecordingBotApplication botApplication = new RecordingBotApplication();
        TelegramPlatform lifecyclePlatform = testPlatform(new FakeApiClient(), successfulTelegramClient(),
                () -> botApplication);

        lifecyclePlatform.start();
        lifecyclePlatform.stop();

        assertEquals("test-token", botApplication.registeredToken);
        assertEquals(lifecyclePlatform, botApplication.consumer);
        assertEquals(1, botApplication.closeCalls);
    }

    @Test
    void failedBotRegistrationIsWrappedAndStopWithoutStartIsSafe() throws Exception {
        TelegramPlatform failingPlatform = testPlatform(new FakeApiClient(), successfulTelegramClient(), () -> {
            throw new Exception("registration failed");
        });

        assertThrows(IllegalStateException.class, failingPlatform::start);
        assertDoesNotThrow(failingPlatform::stop);
        assertDoesNotThrow(() -> testPlatform(new FakeApiClient(), successfulTelegramClient()).stop());
    }

    @Test
    void botApplicationCloseFailureIsIgnored() throws Exception {
        RecordingBotApplication botApplication = new RecordingBotApplication() {
            @Override
            public void close() throws Exception {
                throw new Exception("close failed");
            }
        };
        TelegramPlatform lifecyclePlatform = testPlatform(new FakeApiClient(), successfulTelegramClient(),
                () -> botApplication);

        lifecyclePlatform.start();

        assertDoesNotThrow(lifecyclePlatform::stop);
    }

    @Test
    void notificationListenerDeliversNotificationAndStopsWithPlatform() throws Exception {
        CountDownLatch notificationRequested = new CountDownLatch(1);
        CountDownLatch listenerInterrupted = new CountDownLatch(1);
        ChatApiClient apiClient = new FakeApiClient() {
            private boolean first = true;

            @Override
            public Optional<ChatNotification> awaitNotification(long userId) throws InterruptedException {
                notificationRequested.countDown();
                if (first) {
                    first = false;
                    return Optional.of(new ChatNotification("notification body"));
                }
                try {
                    new CountDownLatch(1).await();
                    return Optional.empty();
                } catch (InterruptedException e) {
                    listenerInterrupted.countDown();
                    throw e;
                }
            }
        };
        RecordingBotApplication botApplication = new RecordingBotApplication();
        TelegramPlatform listenerPlatform = testPlatform(apiClient, successfulTelegramClient(), () -> botApplication);
        listenerPlatform.start();

        listenerPlatform.consume(update(19, 1900, "/help"));
        await(notificationRequested);
        awaitSentText("notification body");
        listenerPlatform.stop();

        assertTrue(listenerInterrupted.await(2, TimeUnit.SECONDS));
        assertTrue(sent.stream().anyMatch(message -> "1900".equals(message.getChatId())
                && message.getText().equals("notification body")));
    }

    @Test
    void notificationPollingIoFailureIsRetriedAndThenInterruptible() throws Exception {
        CountDownLatch firstPoll = new CountDownLatch(1);
        CountDownLatch secondPoll = new CountDownLatch(1);
        ChatApiClient apiClient = new FakeApiClient() {
            private int polls;

            @Override
            public Optional<ChatNotification> awaitNotification(long userId) throws IOException, InterruptedException {
                if (polls++ == 0) {
                    firstPoll.countDown();
                    throw new IOException("poll failed");
                }
                secondPoll.countDown();
                new CountDownLatch(1).await();
                return Optional.empty();
            }
        };
        TelegramPlatform listenerPlatform = testPlatform(apiClient, successfulTelegramClient(),
                RecordingBotApplication::new);
        listenerPlatform.start();

        listenerPlatform.consume(update(21, "/help"));
        await(firstPoll);
        await(secondPoll);
        listenerPlatform.stop();
    }

    @Test
    void interruptDuringNotificationRetryDelayStopsListener() throws Exception {
        CountDownLatch pollFailed = new CountDownLatch(1);
        ChatApiClient apiClient = new FakeApiClient() {
            @Override
            public Optional<ChatNotification> awaitNotification(long userId) throws IOException {
                pollFailed.countDown();
                throw new IOException("poll failed");
            }
        };
        TelegramPlatform listenerPlatform = testPlatform(apiClient, successfulTelegramClient(),
                RecordingBotApplication::new);
        listenerPlatform.start();
        listenerPlatform.consume(update(52, "/help"));

        await(pollFailed);
        listenerPlatform.stop();
    }

    @Test
    void listenerIgnoresTelegramFailureWhileSendingNotification() throws Exception {
        CountDownLatch sendAttempt = new CountDownLatch(1);
        TelegramClient telegramClient = mock(TelegramClient.class);
        when(telegramClient.execute(any(SendMessage.class))).thenAnswer(invocation -> {
            SendMessage message = invocation.getArgument(0);
            if (message.getText().equals("notification body")) {
                sendAttempt.countDown();
                throw new TelegramApiException("delivery failed");
            }
            sent.add(message);
            return null;
        });
        ChatApiClient apiClient = new FakeApiClient() {
            private int polls;

            @Override
            public Optional<ChatNotification> awaitNotification(long userId) throws InterruptedException {
                if (polls++ == 0) {
                    return Optional.of(new ChatNotification("notification body"));
                }
                new CountDownLatch(1).await();
                return Optional.empty();
            }
        };
        TelegramPlatform listenerPlatform = testPlatform(apiClient, telegramClient, RecordingBotApplication::new);
        listenerPlatform.start();
        listenerPlatform.consume(update(33, "/help"));

        await(sendAttempt);
        listenerPlatform.stop();
    }

    @Test
    void repeatedUpdatesDoNotStartDuplicateNotificationListeners() throws Exception {
        AtomicReference<CountDownLatch> pollStarted = new AtomicReference<>(new CountDownLatch(1));
        CountDownLatch listenerInterrupted = new CountDownLatch(1);
        ChatApiClient apiClient = new FakeApiClient() {
            @Override
            public Optional<ChatNotification> awaitNotification(long userId) throws InterruptedException {
                pollStarted.get().countDown();
                try {
                    new CountDownLatch(1).await();
                    return Optional.empty();
                } catch (InterruptedException e) {
                    listenerInterrupted.countDown();
                    throw e;
                }
            }
        };
        TelegramPlatform listenerPlatform = testPlatform(apiClient, successfulTelegramClient(),
                RecordingBotApplication::new);
        listenerPlatform.start();
        listenerPlatform.consume(update(44, "/help"));
        await(pollStarted.get());
        listenerPlatform.consume(update(44, "/help"));
        listenerPlatform.stop();

        assertTrue(listenerInterrupted.await(2, TimeUnit.SECONDS));
    }

    private static Update update(long chatId, String text) {
        return update(chatId, chatId, text);
    }

    private static Update update(long userId, long chatId, String text) {
        User user = user(userId, "tester", "Tester", null);
        Chat chat = Chat.builder().id(chatId).type("private").build();
        Message message = Message.builder()
                .messageId(1)
                .from(user)
                .date(1)
                .chat(chat)
                .text(text)
                .build();
        Update update = new Update();
        update.setMessage(message);
        return update;
    }

    private static Update callbackUpdate(long userId, long chatId, String data) {
        User user = user(userId, "tester", "Tester", null);
        Chat chat = Chat.builder().id(chatId).type("private").build();
        Message message = Message.builder()
                .messageId(1)
                .from(user)
                .date(1)
                .chat(chat)
                .text("Ваши чаты")
                .build();
        CallbackQuery callbackQuery = new CallbackQuery();
        callbackQuery.setId("callback-id");
        callbackQuery.setFrom(user);
        callbackQuery.setChatInstance("chat-instance");
        callbackQuery.setMessage(message);
        callbackQuery.setData(data);
        Update update = new Update();
        update.setCallbackQuery(callbackQuery);
        return update;
    }

    private static User user(long id, String username, String firstName, String lastName) {
        return User.builder().id(id).firstName(firstName == null ? "" : firstName)
                .lastName(lastName).userName(username).isBot(false).build();
    }

    private TelegramPlatform testPlatform(ChatApiClient apiClient, TelegramClient telegramClient) {
        return testPlatform(apiClient, telegramClient, RecordingBotApplication::new);
    }

    private TelegramPlatform testPlatform(ChatApiClient apiClient, TelegramClient telegramClient,
                                          TelegramPlatform.BotApplicationFactory factory) {
        return new TelegramPlatform(apiClient, "test-token", telegramClient, factory);
    }

    private TelegramClient successfulTelegramClient() throws Exception {
        TelegramClient telegramClient = mock(TelegramClient.class);
        when(telegramClient.execute(any(SendMessage.class))).thenAnswer(invocation -> {
            sent.add(invocation.getArgument(0));
            return null;
        });
        return telegramClient;
    }

    private void awaitSentText(String text) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (System.nanoTime() < deadline) {
            if (sent.stream().anyMatch(message -> text.equals(message.getText()))) {
                return;
            }
            Thread.sleep(10);
        }
        assertTrue(sent.stream().anyMatch(message -> text.equals(message.getText())));
    }

    private static void await(CountDownLatch latch) throws InterruptedException {
        assertTrue(latch.await(2, TimeUnit.SECONDS), "Timed out waiting for Telegram worker");
    }

    private static class FakeApiClient extends ChatApiClient {
        private FakeApiClient() {
            super("http://localhost/");
        }

        @Override
        public ApiResponse command(long userId, String command, String argument)
            throws IOException, InterruptedException {
            return ApiResponse.message("fake command response");
        }

        @Override
        public ApiResponse sendMessage(long userId, String senderName, String text)
            throws IOException, InterruptedException {
            return ApiResponse.message("fake message response");
        }

        @Override
        public Optional<ChatNotification> awaitNotification(long userId) throws IOException, InterruptedException {
            return Optional.empty();
        }
    }

    private static class RecordingBotApplication implements TelegramPlatform.BotApplication {
        private String registeredToken;
        private LongPollingUpdateConsumer consumer;
        private int closeCalls;

        @Override
        public void registerBot(String token, LongPollingUpdateConsumer consumer) {
            registeredToken = token;
            this.consumer = consumer;
        }

        @Override
        public void close() throws Exception {
            closeCalls++;
        }
    }
}