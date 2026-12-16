package org.bot.view;

import org.bot.api.client.ChatApiClient;
import org.bot.api.command.ChatCommand;
import org.bot.api.dto.ApiResponse;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.longpolling.TelegramBotsLongPollingApplication;
import org.telegram.telegrambots.longpolling.util.LongPollingSingleThreadUpdateConsumer;
import org.telegram.telegrambots.longpolling.interfaces.LongPollingUpdateConsumer;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Telegram-реализация ChatPlatform.
 */
public class TelegramPlatform implements LongPollingSingleThreadUpdateConsumer {

    private static final Logger LOGGER = Logger.getLogger(TelegramPlatform.class.getName());
    private static final String GENERIC_SENDER_NAME = "Участник";
    private static final Pattern OPEN_CHAT_LINE = Pattern.compile(
            "^\\s*/" + Pattern.quote(ChatCommand.OPEN.commandName()) + "\\s+(\\d+)(?:\\s+.*)?\\s*$");
    private static final List<List<MenuButton>> MAIN_MENU_BUTTONS = List.of(
            List.of(new MenuButton("🎲 Найти чат", ChatCommand.START),
                    new MenuButton("✍️ Новая цепочка", ChatCommand.NEW)),
            List.of(new MenuButton("⏭ Другая цепочка", ChatCommand.SKIP),
                    new MenuButton("💬 Мои чаты", ChatCommand.MY)));
    private static final ReplyKeyboardMarkup MAIN_KEYBOARD = createMainKeyboard();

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

    private record MenuButton(String text, ChatCommand command) {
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
        if (update.hasCallbackQuery()) {
            handleCallbackQuery(update.getCallbackQuery());
            return;
        }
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

        processInput(telegramChatId, userId, messageText);
    }

    private void handleCallbackQuery(CallbackQuery callbackQuery) {
        answerCallback(callbackQuery.getId());
        if (callbackQuery.getMessage() == null) {
            return;
        }

        long telegramChatId = callbackQuery.getMessage().getChatId();
        long userId = callbackQuery.getFrom().getId();
        telegramChatIds.put(userId, telegramChatId);
        if (running) {
            startNotificationListener(userId, telegramChatId);
        }

        String data = callbackQuery.getData();
        if (data == null) {
            return;
        }
        if (data.startsWith("cmd:")) {
            ChatCommand.fromName(data.substring("cmd:".length()))
                    .ifPresent(command -> processInput(telegramChatId, userId,
                            "/" + command.commandName()));
        } else if (data.startsWith(ChatCommand.OPEN.commandName() + ":")) {
            String chatId = data.substring((ChatCommand.OPEN.commandName() + ":").length());
            if (chatId.matches("\\d+")) {
                processInput(telegramChatId, userId, "/" + ChatCommand.OPEN.commandName() + " " + chatId);
            }
        }
    }

    private void answerCallback(String callbackId) {
        try {
            telegramClient.execute(AnswerCallbackQuery.builder().callbackQueryId(callbackId).build());
        } catch (TelegramApiException e) {
            LOGGER.log(Level.FINE, "Не удалось подтвердить нажатие кнопки Telegram", e);
        }
    }

    private void processInput(long telegramChatId, long userId, String messageText) {
        try {
            ApiResponse response;
            ChatCommand buttonCommand = commandForButton(messageText);
            if (buttonCommand != null) {
                String commandName = buttonCommand.commandName();
                response = apiClient.command(userId, commandName, "");
                sendMessage(telegramChatId, response.message(),
                        createContextKeyboard(commandName, response.message()));
            } else if (messageText.startsWith("/")) {
                int separator = messageText.indexOf(' ');
                String command = separator < 0 ? messageText.substring(1) : messageText.substring(1, separator);
                String argument = separator < 0 ? "" : messageText.substring(separator + 1).trim();
                response = apiClient.command(userId, command, argument);
                sendMessage(telegramChatId, response.message(), createContextKeyboard(command, response.message()));
            } else {
                response = apiClient.sendMessage(userId, GENERIC_SENDER_NAME, messageText);
                sendMessage(telegramChatId, response.message());
            }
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
        sendMessage(telegramChatId, text, null);
    }

    private void sendMessage(long telegramChatId, String text, InlineKeyboardMarkup inlineKeyboard) {
        SendMessage reply = SendMessage.builder().chatId(telegramChatId).text(text)
                .replyMarkup(inlineKeyboard == null ? MAIN_KEYBOARD : inlineKeyboard).build();
        try {
            telegramClient.execute(reply);
        } catch (TelegramApiException e) {
            throw new IllegalStateException("Не удалось отправить ответ пользователю", e);
        }
    }

    private static ReplyKeyboardMarkup createMainKeyboard() {
        List<KeyboardRow> rows = new ArrayList<>();
        for (List<MenuButton> menuRow : MAIN_MENU_BUTTONS) {
            KeyboardRow row = new KeyboardRow();
            menuRow.stream()
                    .map(MenuButton::text)
                    .map(text -> KeyboardButton.builder().text(text).build())
                    .forEach(row::add);
            rows.add(row);
        }
        return ReplyKeyboardMarkup.builder()
                .keyboard(rows)
                .resizeKeyboard(true)
                .build();
    }

    private static ChatCommand commandForButton(String text) {
        return MAIN_MENU_BUTTONS.stream()
                .flatMap(List::stream)
                .filter(button -> button.text().equals(text))
                .map(MenuButton::command)
                .findFirst()
                .orElse(null);
    }

    private static InlineKeyboardMarkup createContextKeyboard(String command, String response) {
        ChatCommand knownCommand = ChatCommand.fromName(command).orElse(null);
        if (knownCommand == ChatCommand.START) {
            return inlineKeyboard(List.of(
                    inlineKeyboardRow(inlineButton("🎲 Другой чат", commandCallback(ChatCommand.SKIP)),
                            inlineButton("✍️ Новая цепочка", commandCallback(ChatCommand.NEW))),
                    inlineKeyboardRow(inlineButton("❔ Как пользоваться", commandCallback(ChatCommand.HELP)))));
        }
        if (knownCommand == ChatCommand.MY) {
            return createChatListKeyboard(response);
        }
        return null;
    }

    private static InlineKeyboardMarkup createChatListKeyboard(String response) {
        List<InlineKeyboardRow> rows = new ArrayList<>();
        InlineKeyboardRow row = new InlineKeyboardRow();
        for (String line : response.split("\\R")) {
            Matcher matcher = OPEN_CHAT_LINE.matcher(line);
            if (!matcher.matches()) {
                continue;
            }
            String chatId = matcher.group(1);
            row.add(inlineButton("Чат №" + chatId, ChatCommand.OPEN.commandName() + ":" + chatId));
            if (row.size() == 2) {
                rows.add(row);
                row = new InlineKeyboardRow();
            }
        }
        if (!row.isEmpty()) {
            rows.add(row);
        }
        return rows.isEmpty() ? null : inlineKeyboard(rows);
    }

    private static InlineKeyboardMarkup inlineKeyboard(List<InlineKeyboardRow> rows) {
        return InlineKeyboardMarkup.builder().keyboard(rows).build();
    }

    private static InlineKeyboardRow inlineKeyboardRow(InlineKeyboardButton... buttons) {
        InlineKeyboardRow row = new InlineKeyboardRow();
        row.addAll(List.of(buttons));
        return row;
    }

    private static InlineKeyboardButton inlineButton(String text, String callbackData) {
        return InlineKeyboardButton.builder().text(text).callbackData(callbackData).build();
    }

    private static String commandCallback(ChatCommand command) {
        return "cmd:" + command.commandName();
    }

}
