package org.bot.server;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NotificationHubTest {
    @Test
    void evictsOldestNotificationAcrossUsersAndPreservesDeliveryOrder() throws InterruptedException {
        NotificationHub hub = new NotificationHub(2, 1024);
        hub.publish(1, List.of(10L), "old");
        hub.publish(2, List.of(20L), "first");
        hub.publish(3, List.of(20L), "second");

        assertNull(hub.await(10, Duration.ZERO));
        assertTrue(hub.await(20, Duration.ZERO).text().endsWith("first"));
        assertTrue(hub.await(20, Duration.ZERO).text().endsWith("second"));
        assertNull(hub.await(20, Duration.ZERO));
    }

    @Test
    void boundsQueuedTextAndKeepsValidNotificationsWhenOneIsTooLarge() throws InterruptedException {
        NotificationHub hub = new NotificationHub(10, 128);
        hub.publish(1, List.of(10L), "a".repeat(60));
        hub.publish(2, List.of(20L), "b".repeat(60));
        hub.publish(3, List.of(30L), "c".repeat(128));

        assertNull(hub.await(10, Duration.ZERO));
        assertNull(hub.await(30, Duration.ZERO));
        assertTrue(hub.await(20, Duration.ZERO).text().endsWith("b".repeat(60)));
    }

    @Test
    void oneInactiveUserCannotFillTheGlobalQueue() throws InterruptedException {
        NotificationHub hub = new NotificationHub(33, 8192);
        hub.publish(1, List.of(10L), "another user's notification");
        for (int index = 0; index < 35; index++) {
            hub.publish(2, List.of(20L), "update " + index);
        }

        assertTrue(hub.await(10, Duration.ZERO).text().endsWith("another user's notification"));
        assertTrue(hub.await(20, Duration.ZERO).text().endsWith("update 3"));
    }
}
