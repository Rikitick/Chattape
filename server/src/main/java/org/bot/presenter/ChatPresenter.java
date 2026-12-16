package org.bot.presenter;

import org.bot.api.command.ChatCommand;
import org.bot.model.MessageEntity;
import org.bot.repository.ChatRepository;

import java.math.BigInteger;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Бизнес-логика чат-рулетки
 */
public class ChatPresenter {

    private static final int MAX_CHAT_SIZE = 10;
    private static final List<String> PSEUDONYM_NAMES = List.of(
            "Александр", "Алексей", "Андрей", "Анна", "Артём", "Валерия", "Василий", "Вера",
            "Виктор", "Виктория", "Владимир", "Дарья", "Даниил", "Денис", "Дмитрий", "Ева",
            "Евгений", "Екатерина", "Иван", "Игорь", "Илья", "Ирина", "Кирилл", "Ксения",
            "Лев", "Максим", "Мария", "Михаил", "Наталья", "Никита", "Олег", "Ольга",
            "Павел", "Полина", "Роман", "Светлана", "Сергей", "София", "Татьяна", "Фёдор",
            "Юлия", "Ярослав");

    private final ChatRepository repository;
    private final MessageTexts texts;
    private final ConcurrentMap<Long, Integer> activeChats = new ConcurrentHashMap<>();
    private final SecureRandom pseudonymRandom = new SecureRandom();
    private BigInteger pseudonymSuffix = BigInteger.valueOf(100);

    public ChatPresenter(ChatRepository repository) {
        this(repository, new MessageTexts());
    }

    public ChatPresenter(ChatRepository repository, MessageTexts texts) {
        this.repository = repository;
        this.texts = texts;
    }

    /** Доступ к себе для тестов. */
    ChatPresenter getSelf() {
        return this;
    }

    // ---------- обработчики команд ----------

    public String handleStart(long userId) {
        return texts.startMessage() + "\n\n" + loadRandomChat(userId);
    }

    public String handleHelp() {
        return texts.helpMessage();
    }

    public String handleNew(long userId) {
        activeChats.put(userId, repository.createChat());
        return texts.newChat() + "\n\n" + texts.randomPseudonymNote();
    }

    public String handleSkip(long userId) {
        return texts.skipChat() + "\n" + loadRandomChat(userId);
    }

    public String handleMy(long userId) {
        return listUserChats(userId);
    }

    public String handleOpen(long userId, String arg) {
        int chatId;
        try {
            chatId = Integer.parseInt(arg);
        } catch (NumberFormatException e) {
            return texts.openUsage();
        }

        List<MessageEntity> chat = repository.getChatById(chatId);
        if (chat.isEmpty()) {
            return texts.chatNotFound();
        }

        boolean participated = chat.stream().anyMatch(m -> m.getUserId() == userId);
        if (!participated) {
            return texts.notParticipated();
        }

        return renderChat(chat) + "\n\n" + texts.pseudonymAssigned(pseudonymInChat(chatId, userId));
    }

    public String handleUnknownCommand() {
        return texts.unknownCommand();
    }

    public String handleMessage(long userId, String senderName, String messageText) {
        return handleMessageWithUpdates(userId, senderName, messageText).response();
    }

    public synchronized MessageResult handleMessageWithUpdates(long userId, String senderName, String messageText) {
        if (!activeChats.containsKey(userId)) {
            return new MessageResult(texts.noActiveChat(), List.of(), "", -1);
        }

        int chatId = activeChats.get(userId);
        if (repository.getChatSize(chatId) >= MAX_CHAT_SIZE) {
            activeChats.remove(userId);
            return new MessageResult(texts.chatFull(), List.of(), "", chatId);
        }

        Set<String> namesInChat = namesInChat(chatId);
        String pseudonym = pseudonymForMessage(namesInChat);
        repository.addMessage(new MessageEntity(chatId, userId, pseudonym, messageText));
        activeChats.remove(userId);
        List<MessageEntity> chat = repository.getChatById(chatId);
        List<Long> recipientIds = chat.stream()
                .map(MessageEntity::getUserId)
                .filter(participantId -> participantId != userId)
                .distinct()
                .toList();
        String chatText = renderChat(chat);
        return new MessageResult(texts.messageSaved() + "\n\n"
                + texts.pseudonymAssigned(pseudonym) + "\n\n" + chatText, recipientIds, chatText, chatId);
    }

    public record MessageResult(String response, List<Long> recipientIds, String chatText, int chatId) {
    }

    // ---------- вспомогательные методы ----------

    private String loadRandomChat(long userId) {
        List<MessageEntity> messages = repository.getRandomChat(userId);
        if (messages.isEmpty()) {
            return texts.noChatsAvailable();
        }
        activeChats.put(userId, messages.get(0).getChatId());
        return renderChat(messages) + "\n\n" + texts.randomPseudonymNote();
    }

    private String listUserChats(long userId) {
        List<Integer> chats = repository.getUserChats(userId);
        if (chats.isEmpty()) {
            return texts.myChatsEmpty();
        }
        StringBuilder sb = new StringBuilder(texts.myChatsHeader());
        for (int id : chats) {
            sb.append("\n  /").append(ChatCommand.OPEN.commandName()).append(' ').append(id)
                    .append(" — псевдоним: ")
                    .append(pseudonymInChat(id, userId));
            if (repository.getChatSize(id) > MAX_CHAT_SIZE) {
                sb.append(" (заполнен)");
            }
        }
        return sb.toString();
    }

    private String renderChat(List<MessageEntity> chat) {
        StringBuilder sb = new StringBuilder();
        for (MessageEntity m : chat) {
            sb.append(m.getNameSender()).append(": ").append(m.getText()).append('\n');
        }
        return sb.toString().trim();
    }

    private String pseudonymInChat(int chatId, long userId) {
        return repository.getChatById(chatId).stream()
                .filter(message -> message.getUserId() == userId)
                .reduce((first, next) -> next)
                .map(MessageEntity::getNameSender)
                .orElse("не назначено");
    }

    private Set<String> namesInChat(int chatId) {
        Set<String> namesInChat = new HashSet<>();
        repository.getChatById(chatId).stream()
                .map(MessageEntity::getNameSender)
                .forEach(namesInChat::add);
        return namesInChat;
    }

    private String pseudonymForMessage(Set<String> namesInChat) {
        List<String> availableNames = PSEUDONYM_NAMES.stream()
                .filter(name -> !namesInChat.contains(name))
                .toList();
        if (!availableNames.isEmpty()) {
            return availableNames.get(pseudonymRandom.nextInt(availableNames.size()));
        }

        String candidate;
        do {
            candidate = PSEUDONYM_NAMES.get(pseudonymRandom.nextInt(PSEUDONYM_NAMES.size()))
                    + " " + pseudonymSuffix;
            pseudonymSuffix = pseudonymSuffix.add(BigInteger.ONE);
        } while (namesInChat.contains(candidate));
        return candidate;
    }
}
