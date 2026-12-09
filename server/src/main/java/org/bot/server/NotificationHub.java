package org.bot.server;

import org.bot.api.dto.ChatNotification;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

public class NotificationHub {
    private final ConcurrentMap<Long, BlockingQueue<ChatNotification>> pending = new ConcurrentHashMap<>();

    public void publish(int chatId, List<Long> userIds, String chatText) {
        ChatNotification notification = new ChatNotification(
                "В чате №" + chatId + " появилось новое сообщение:\n\n" + chatText);
        for (long userId : userIds) {
            queueFor(userId).offer(notification);
        }
    }

    public ChatNotification await(long userId, Duration timeout) throws InterruptedException {
        return queueFor(userId).poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    private BlockingQueue<ChatNotification> queueFor(long userId) {
        return pending.computeIfAbsent(userId, ignored -> new LinkedBlockingQueue<>());
    }
}