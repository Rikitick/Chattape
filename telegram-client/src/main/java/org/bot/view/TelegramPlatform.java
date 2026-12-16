package org.bot.view;

import org.bot.api.client.ChatApiClient;
import org.bot.api.dto.ApiResponse;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.longpolling.TelegramBotsLongPollingApplication;
import org.telegram.telegrambots.longpolling.util.LongPollingSingleThreadUpdateConsumer;
import org.telegram.telegrambots.longpolling.interfaces.LongPollingUpdateConsumer;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Telegram-реализация ChatPlatform.
 */
public class TelegramPlatform implements LongPollingSingleThreadUpdateConsumer {

    private static final Logger LOGGER = Logger.getLogger(TelegramPlatform.class.getName());

    private final ChatApiClient apiClient;
    private final String botToken;
    private final TelegramClient telegramClient;
    private final BotApplicationFactory botApplicationFactory;
    private final ConcurrentMap<Long, Thread> notificationListeners = new ConcurrentHashMap<>();
    private final ConcurrentMap<Long, Long> telegramChatIds = new ConcurrentHashMap<>();
    private volatile boolean running;
    private BotApplication botsApplication;

    public TelegramPlatform(ChatApiClient apiClient, String botToken) {
        this(apiClient, botToken, new OkHttpTelegramClient(botToken));
    }

    public TelegramPlatform(ChatApiClient apiClient, String botToken, TelegramClient telegramClient) {
        this(apiClient, botToken, telegramClient, TelegramBotApplication::new);
    }

    TelegramPlatform(ChatApiClient apiClient, String botToken, TelegramClient telegramClient,
                     BotApplicationFactory botApplicationFactory) {
        this.apiClient = apiClient;
        this.botToken = botToken;
        this.telegramClient = telegramClient;
        this.botApplicationFactory = botApplicationFactory;
    }

    @FunctionalInterface
    interface BotApplicationFactory {
        BotApplication create() throws Exception;
    }

    interface BotApplication {
        void registerBot(String token, LongPollingUpdateConsumer consumer) throws Exception;

        void close() throws Exception;
    }

    private static final class TelegramBotApplication implements BotApplication {
        private final TelegramBotsLongPollingApplication application = new TelegramBotsLongPollingApplication();

        @Override
        public void registerBot(String token, LongPollingUpdateConsumer consumer) throws Exception {
            application.registerBot(token, consumer);
        }

        @Override
        public void close() throws Exception {
            application.close();
        }
    }

    /** Формирование имени отправителя для тестов. */
    public String getSenderName(org.telegram.telegrambots.meta.api.objects.User user) {
        if (user.getUserName() != null && !user.getUserName().isBlank()) {
            return user.getUserName();
        }
        String firstName = user.getFirstName() == null ? "" : user.getFirstName();
        String lastName = user.getLastName() == null ? "" : user.getLastName();
        String fullName = (firstName + " " + lastName).trim();
        return fullName.isEmpty() ? Long.toString(user.getId()) : fullName;
    }

    public void start() {
        try {
            running = true;
            botsApplication = botApplicationFactory.create();
            botsApplication.registerBot(botToken, this);
        } catch (Exception e) {
            running = false;
            throw new IllegalStateException("Failed to start Telegram bot", e);
        }
    }

    public void stop() {
        running = false;
        notificationListeners.values().forEach(Thread::interrupt);
        if (botsApplication != null) {
            try {
                botsApplication.close();
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void consume(Update update) {
        if (!update.hasMessage() || !update.getMessage().hasText()) {
            return;
        }

        var incoming = update.getMessage();
        String messageText = incoming.getText().trim();
        long telegramChatId = incoming.getChatId();
        long userId = incoming.getFrom().getId();
        telegramChatIds.put(userId, telegramChatId);
        if (running) {
            startNotificationListener(userId, telegramChatId);
        }

        try {
            ApiResponse response;
            if (messageText.startsWith("/")) {
                int separator = messageText.indexOf(' ');
                String command = separator < 0 ? messageText.substring(1) : messageText.substring(1, separator);
                String argument = separator < 0 ? "" : messageText.substring(separator + 1).trim();
                response = apiClient.command(userId, command, argument);
            } else {
                response = apiClient.sendMessage(userId, getSenderName(incoming.getFrom()), messageText);
            }
            sendMessage(telegramChatId, response.message());
        } catch (IOException e) {
            sendMessage(telegramChatId, "Не удалось связаться с сервером. Попробуйте позже.");
            LOGGER.log(Level.WARNING, "Chat API request failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            sendMessage(telegramChatId, "Запрос прерван. Попробуйте позже.");
        }
    }

    private void startNotificationListener(long userId, long initialChatId) {
        notificationListeners.computeIfAbsent(userId, ignored -> {
            telegramChatIds.putIfAbsent(userId, initialChatId);
            Thread listener = new Thread(() -> {
                while (!Thread.currentThread().isInterrupted()) {
                    try {
                        apiClient.awaitNotification(userId).ifPresent(notification -> {
                            long chatId = telegramChatIds.get(userId);
                            try {
                                sendMessage(chatId, notification.text());
                            } catch (IllegalStateException e) {
                                LOGGER.log(Level.WARNING, "Не удалось отправить уведомление в Telegram", e.getCause());
                            }
                        });
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } catch (IOException e) {
                        LOGGER.log(Level.WARNING, "Не удалось получить уведомление с сервера", e);
                        try {
                            Thread.sleep(1000);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                        }
                    }
                }
            }, "chat-notifications-" + userId);
            listener.setDaemon(true);
            listener.start();
            return listener;
        });
    }

    private void sendMessage(long telegramChatId, String text) {
        SendMessage reply = SendMessage.builder().chatId(telegramChatId).text(text).build();
        try {
            telegramClient.execute(reply);
        } catch (TelegramApiException e) {
            throw new IllegalStateException("Не удалось отправить ответ пользователю", e);
        }
    }

}
