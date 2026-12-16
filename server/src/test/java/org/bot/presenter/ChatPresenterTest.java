package org.bot.presenter;

import org.bot.model.MessageEntity;
import org.bot.repository.InMemoryChatRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatPresenterTest {
    private InMemoryChatRepository repository;
    private ChatPresenter presenter;

    @BeforeEach
    void setUp() {
        repository = new InMemoryChatRepository();
        presenter = new ChatPresenter(repository);
    }

    @Test
    void newChatAcceptsOneMessageAndThenClearsActiveChat() {
        presenter.handleNew(1);

        ChatPresenter.MessageResult result = presenter.handleMessageWithUpdates(1, "alice", "hello");

        assertTrue(result.response().contains("ответ добавлен в цепочку"));
        assertTrue(result.chatText().endsWith(": hello"));
        assertFalse(result.chatText().contains("alice"));
        assertEquals(1, repository.getAllMessages().size());
        assertTrue(presenter.handleMessage(1, "alice", "second").contains("нет активной цепочки"));
    }

    @Test
    void assignsRandomPseudonymsPerMessageAndShowsTheHistoricalName() {
        String newChatResponse = presenter.handleNew(1);
        assertTrue(newChatResponse.contains("случайное имя"));
        assertFalse(newChatResponse.contains("Ваше имя в этой цепочке:"));

        ChatPresenter.MessageResult firstMessage = presenter.handleMessageWithUpdates(1, "alice", "hello");
        String firstAlias = repository.getAllMessages().get(0).getNameSender();
        String secondUserChat = presenter.handleStart(2);
        ChatPresenter.MessageResult secondMessage = presenter.handleMessageWithUpdates(2, "bob", "reply");
        String secondAlias = repository.getAllMessages().get(1).getNameSender();
        presenter.handleStart(3);
        presenter.handleMessage(3, "carol", "another reply");
        String thirdAlias = repository.getAllMessages().get(2).getNameSender();

        assertTrue(firstMessage.chatText().startsWith(firstAlias + ": hello"));
        assertTrue(firstMessage.response().contains("Ваше имя в этой цепочке: " + firstAlias));
        assertTrue(secondUserChat.contains(firstAlias + ": hello"));
        assertTrue(secondUserChat.contains("Для Вашего сообщения будет выбрано случайное имя"));
        assertNotEquals(firstAlias, secondAlias);
        assertNotEquals(firstAlias, thirdAlias);
        assertNotEquals(secondAlias, thirdAlias);
        assertTrue(secondMessage.response().contains("Ваше имя в этой цепочке: " + secondAlias));
        assertFalse(secondUserChat.contains("alice"));
        assertTrue(presenter.handleOpen(1, "1").contains("Ваше имя в этой цепочке: " + firstAlias));
        assertTrue(presenter.handleMy(1).contains("псевдоним: " + firstAlias));
    }

    @Test
    void eachMessageGetsAUniqueNameAndStoredNamesRemainInChatHistory() {
        presenter.handleNew(1);
        ChatPresenter.MessageResult firstMessage = presenter.handleMessageWithUpdates(1, "alice", "first message");
        String firstAlias = repository.getAllMessages().get(0).getNameSender();
        presenter.handleStart(2);
        presenter.handleMessage(2, "bob", "second message");
        presenter.handleStart(3);
        ChatPresenter.MessageResult thirdMessage = presenter.handleMessageWithUpdates(3, "carol", "third message");

        var chat = repository.getChatById(1);
        assertEquals(3, chat.size());
        assertEquals((long) chat.size(), chat.stream().map(message -> message.getNameSender()).distinct().count());
        assertTrue(firstMessage.response().contains("Ваше имя в этой цепочке: " + firstAlias));
        assertTrue(thirdMessage.response().contains("Ваше имя в этой цепочке: " + chat.get(2).getNameSender()));
        assertTrue(presenter.handleOpen(1, "1").contains(firstAlias + ": first message"));
        assertTrue(presenter.handleMy(1).contains("псевдоним: " + firstAlias));
    }

    @Test
    void skipsOccupiedNumericSuffixWhenAllBasePseudonymsAreTaken() throws ReflectiveOperationException {
        // Лимит сообщений не позволяет исчерпать список имён через отправку в чат.
        Field namesField = ChatPresenter.class.getDeclaredField("PSEUDONYM_NAMES");
        namesField.setAccessible(true);
        List<String> baseNames = ((List<?>) namesField.get(null)).stream().map(String.class::cast).toList();
        Set<String> occupiedNames = new HashSet<>(baseNames);
        for (String name : baseNames) {
            occupiedNames.add(name + " 100");
        }

        Method generatePseudonym = ChatPresenter.class.getDeclaredMethod("pseudonymForMessage", Set.class);
        generatePseudonym.setAccessible(true);
        String pseudonym = (String) generatePseudonym.invoke(presenter, occupiedNames);

        assertTrue(baseNames.stream().anyMatch(name -> pseudonym.equals(name + " 101")), pseudonym);
    }

    @Test
    void startMessageBrieflyExplainsTheBotAndNextAction() {
        String response = presenter.handleStart(1);

        assertTrue(response.contains("анонимная чат-рулетка"));
        assertTrue(response.contains("создайте новую цепочку"));
        assertFalse(response.contains("Команды:"));
    }

    @Test
    void messageUpdateListsOtherChatParticipants() {
        presenter.handleNew(1);
        presenter.handleMessage(1, "alice", "hello");
        presenter.handleStart(2);

        ChatPresenter.MessageResult result = presenter.handleMessageWithUpdates(2, "bob", "reply");

        assertEquals(java.util.List.of(1L), result.recipientIds());
        assertTrue(result.chatText().contains("hello"));
        assertTrue(result.chatText().contains("reply"));
        assertFalse(result.chatText().contains("alice"));
        assertFalse(result.chatText().contains("bob"));
    }

    @Test
    void userCannotReceiveAChatTheyAlreadyJoined() {
        presenter.handleNew(1);
        presenter.handleMessage(1, "alice", "hello");

        assertTrue(presenter.handleStart(1).contains("нет доступных цепочек"));
    }

    @Test
    void usersCannotOpenChatsTheyDidNotJoin() {
        presenter.handleNew(1);
        presenter.handleMessage(1, "alice", "hello");

        assertTrue(presenter.handleOpen(2, "1").contains("не участвовали"));
        assertFalse(presenter.handleOpen(1, "1").isBlank());
    }

    @Test
    void myMarksOnlyChatsWithMoreThanTenMessagesAsFull() {
        int overLimitChatId = repository.createChat();
        int atLimitChatId = repository.createChat();
        for (int index = 0; index < 11; index++) {
            repository.addMessage(new org.bot.model.MessageEntity(
                    overLimitChatId, 1, "alice", "over " + index));
        }
        for (int index = 0; index < 10; index++) {
            repository.addMessage(new org.bot.model.MessageEntity(
                    atLimitChatId, 1, "alice", "limit " + index));
        }

        String result = presenter.handleMy(1);

        assertTrue(result.contains("/open " + overLimitChatId + " — псевдоним: alice (заполнен)"));
        assertTrue(result.contains("/open " + atLimitChatId + " — псевдоним: alice\n")
                || result.endsWith("/open " + atLimitChatId + " — псевдоним: alice"));
        assertFalse(result.contains("/open " + atLimitChatId + " — псевдоним: alice (заполнен)"));
    }

    @Test
    void fullChatIsNotAssignedToAnotherParticipant() {
        presenter.handleNew(1);
        presenter.handleMessage(1, "user1", "message1");
        for (int userId = 2; userId <= 10; userId++) {
            presenter.handleStart(userId);
            presenter.handleMessage(userId, "user" + userId, "message" + userId);
        }
        assertTrue(presenter.handleStart(11).contains("нет доступных цепочек"));
        assertTrue(presenter.handleMessage(11, "user11", "message11").contains("нет активной цепочки"));
        assertEquals(10, repository.getChatSize(1));
    }

    @Test
    void rejectsMessageIfActiveChatBecameFullAfterAssignment() {
        presenter.handleNew(12);
        int chatId = repository.getCreatedChatsCount();
        for (int index = 0; index < 10; index++) {
            repository.addMessage(new org.bot.model.MessageEntity(
                    chatId, index + 20, "participant" + index, "message" + index));
        }

        ChatPresenter.MessageResult result = presenter.handleMessageWithUpdates(12, "alice", "late reply");

        assertTrue(result.response().contains("уже заполнен"));
        assertEquals(chatId, result.chatId());
        assertEquals(10, repository.getChatSize(chatId));
        assertTrue(presenter.handleMessage(12, "alice", "another reply").contains("нет активной цепочки"));
    }

    @Test
    void concurrentMessagesCompeteForTheLastSlotInAChat() throws Exception {
        int chatId = repository.createChat();
        for (int user = 1; user <= 9; user++) {
            repository.addMessage(new MessageEntity(chatId, user, "participant" + user, "message" + user));
        }
        int participants = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService callers = Executors.newFixedThreadPool(participants);
        try {
            List<Future<ChatPresenter.MessageResult>> results = new ArrayList<>();
            for (int index = 0; index < participants; index++) {
                long userId = 100L + index;
                presenter.handleStart(userId);
                results.add(callers.submit(() -> {
                    start.await();
                    return presenter.handleMessageWithUpdates(userId, "guest", "reply");
                }));
            }
            start.countDown();

            int saved = 0;
            int rejected = 0;
            for (Future<ChatPresenter.MessageResult> future : results) {
                String response = future.get(5, TimeUnit.SECONDS).response();
                if (response.contains("ответ добавлен в цепочку")) {
                    saved++;
                } else if (response.contains("уже заполнен")) {
                    rejected++;
                }
            }
            assertEquals(1, saved);
            assertEquals(participants - 1, rejected);
            assertEquals(10, repository.getChatSize(chatId));
        } finally {
            callers.shutdownNow();
        }
    }
}