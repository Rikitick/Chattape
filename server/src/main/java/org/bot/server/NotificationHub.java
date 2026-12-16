package org.bot.server;

import org.bot.api.dto.ChatNotification;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

public class NotificationHub {
    private static final int MAX_PENDING_PER_USER = 32;
    private final int maxPending;
    private final int maxPendingChars;
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<Long, Inbox> inboxes = new HashMap<>();
    private final Set<Pending> pending = new LinkedHashSet<>();
    private int pendingChars;

    public NotificationHub() {
        this(1024, 16 * 1024 * 1024);
    }

    NotificationHub(int maxPending, int maxPendingChars) {
        if (maxPending < 1 || maxPendingChars < 1) {
            throw new IllegalArgumentException("Notification queue limits must be positive");
        }
        this.maxPending = maxPending;
        this.maxPendingChars = maxPendingChars;
    }

    public void publish(int chatId, List<Long> userIds, String chatText) {
        if (userIds.isEmpty()) {
            return;
        }
        ChatNotification notification = new ChatNotification(
                "В чате №" + chatId + " появилось новое сообщение:\n\n" + chatText);
        int size = notification.text().length();
        if (size > maxPendingChars) {
            return;
        }
        lock.lock();
        try {
            for (long userId : userIds) {
                Inbox inbox = inboxes.get(userId);
                if (inbox != null && inbox.queue.size() >= MAX_PENDING_PER_USER) {
                    removeOldest(inbox.queue.getFirst());
                }
                while (pending.size() >= maxPending || pendingChars > maxPendingChars - size) {
                    removeOldest(pending.iterator().next());
                }
                inbox = inboxes.computeIfAbsent(userId, ignored -> new Inbox());
                Pending queued = new Pending(userId, notification);
                inbox.queue.addLast(queued);
                pending.add(queued);
                pendingChars += size;
                inbox.ready.signal();
            }
        } finally {
            lock.unlock();
        }
    }

    public ChatNotification await(long userId, Duration timeout) throws InterruptedException {
        long remaining = timeout.toNanos();
        lock.lockInterruptibly();
        try {
            Inbox inbox = inboxes.computeIfAbsent(userId, ignored -> new Inbox());
            inbox.waiters++;
            try {
                while (inbox.queue.isEmpty()) {
                    if (remaining <= 0) {
                        return null;
                    }
                    remaining = inbox.ready.awaitNanos(remaining);
                }
                Pending oldest = inbox.queue.getFirst();
                removeOldest(oldest);
                return oldest.notification;
            } finally {
                inbox.waiters--;
                removeEmptyInbox(userId, inbox);
            }
        } finally {
            lock.unlock();
        }
    }

    private void removeOldest(Pending entry) {
        Inbox inbox = inboxes.get(entry.userId);
        inbox.queue.removeFirst();
        pending.remove(entry);
        pendingChars -= entry.notification.text().length();
        removeEmptyInbox(entry.userId, inbox);
    }

    private void removeEmptyInbox(long userId, Inbox inbox) {
        if (inbox.waiters == 0 && inbox.queue.isEmpty()) {
            inboxes.remove(userId);
        }
    }

    private final class Inbox {
        private final ArrayDeque<Pending> queue = new ArrayDeque<>();
        private final Condition ready = lock.newCondition();
        private int waiters;
    }

    private static final class Pending {
        private final long userId;
        private final ChatNotification notification;

        private Pending(long userId, ChatNotification notification) {
            this.userId = userId;
            this.notification = notification;
        }
    }
}
