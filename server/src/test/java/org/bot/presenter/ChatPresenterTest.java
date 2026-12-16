package org.bot.presenter;

import org.bot.repository.InMemoryChatRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

        assertTrue(result.response().contains("Сообщение сохранено"));
        assertEquals("alice: hello", result.chatText());
        assertEquals(1, repository.getAllMessages().size());
        assertTrue(presenter.handleMessage(1, "alice", "second").contains("нет чатов"));
    }

    @Test
    void messageUpdateListsOtherChatParticipants() {
        presenter.handleNew(1);
        presenter.handleMessage(1, "alice", "hello");
        presenter.handleStart(2);

        ChatPresenter.MessageResult result = presenter.handleMessageWithUpdates(2, "bob", "reply");

        assertEquals(java.util.List.of(1L), result.recipientIds());
        assertTrue(result.chatText().contains("alice: hello"));
        assertTrue(result.chatText().contains("bob: reply"));
    }

    @Test
    void userCannotReceiveAChatTheyAlreadyJoined() {
        presenter.handleNew(1);
        presenter.handleMessage(1, "alice", "hello");

        assertTrue(presenter.handleStart(1).contains("нет доступных чатов"));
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

        assertTrue(result.contains("/open " + overLimitChatId + " (заполнен)"));
        assertTrue(result.contains("/open " + atLimitChatId + "\n")
                || result.endsWith("/open " + atLimitChatId));
        assertFalse(result.contains("/open " + atLimitChatId + " (заполнен)"));
    }

    @Test
    void fullChatIsNotAssignedToAnotherParticipant() {
        presenter.handleNew(1);
        presenter.handleMessage(1, "user1", "message1");
        for (int userId = 2; userId <= 10; userId++) {
            presenter.handleStart(userId);
            presenter.handleMessage(userId, "user" + userId, "message" + userId);
        }
        assertTrue(presenter.handleStart(11).contains("нет доступных чатов"));
        assertTrue(presenter.handleMessage(11, "user11", "message11").contains("нет чатов"));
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
        assertTrue(presenter.handleMessage(12, "alice", "another reply").contains("нет чатов"));
    }
}