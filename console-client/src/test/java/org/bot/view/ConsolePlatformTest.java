package org.bot.view;

import org.bot.api.client.ChatApiClient;
import org.bot.api.dto.ApiResponse;
import org.bot.api.dto.ChatNotification;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsolePlatformTest {
    private final InputStream originalInput = System.in;
    private final PrintStream originalOutput = System.out;

    @AfterEach
    void restoreStreams() {
        System.setIn(originalInput);
        System.setOut(originalOutput);
    }

    @Test
    void parsesCommandsAndMessagesAndReportsServerErrors() throws Exception {
        QueueInputStream input = installInput();
        ByteArrayOutputStream output = installOutput();
        RecordingApiClient apiClient = new RecordingApiClient();
        ConsolePlatform platform = new ConsolePlatform(apiClient, 42, "tester");
        Thread console = start(platform);

        await(apiClient.notificationPollStarted);
        input.send("\n/help\n/new 7\n/my\n/open 2\nhello\n/fail\n/exit\n");
        console.join(3000);

        assertFalse(console.isAlive());
        assertEquals(List.of("help:", "new:7", "my:", "open:2"), apiClient.commands);
        assertEquals(List.of("42:tester:hello"), apiClient.messages);
        assertTrue(output.toString(StandardCharsets.UTF_8).contains("API unavailable"));
        assertTrue(output.toString(StandardCharsets.UTF_8).contains("До свидания!"));
    }

    @Test
    void printsNotificationsAndStopsNotificationListenerOnExit() throws Exception {
        QueueInputStream input = installInput();
        ByteArrayOutputStream output = installOutput();
        RecordingApiClient apiClient = new RecordingApiClient();
        apiClient.notification = new ChatNotification("update from chat 12");
        ConsolePlatform platform = new ConsolePlatform(apiClient, -1, "console");
        Thread console = start(platform);

        await(apiClient.notificationPollStarted);
        awaitOutput(output, "update from chat 12");
        input.send("/exit\n");
        console.join(3000);

        assertFalse(console.isAlive());
        assertTrue(output.toString(StandardCharsets.UTF_8).contains("update from chat 12"));
        assertTrue(apiClient.listenerInterrupted.await(1, TimeUnit.SECONDS));
    }

    @Test
    void reportsNotificationPollingFailureAndStopsListener() throws Exception {
        QueueInputStream input = installInput();
        ByteArrayOutputStream output = installOutput();
        RecordingApiClient apiClient = new RecordingApiClient();
        apiClient.failFirstNotificationPoll = true;
        ConsolePlatform platform = new ConsolePlatform(apiClient, -1, "console");
        Thread console = start(platform);

        await(apiClient.notificationFailureReported);
        awaitOutput(output, "notification offline");
        input.send("/exit\n");
        console.join(3000);

        assertFalse(console.isAlive());
        assertTrue(output.toString(StandardCharsets.UTF_8).contains("notification offline"));
    }

    @Test
    void ignoresEmptyNotificationPollResponse() throws Exception {
        QueueInputStream input = installInput();
        ByteArrayOutputStream output = installOutput();
        RecordingApiClient apiClient = new RecordingApiClient();
        apiClient.returnEmptyFirstNotification = true;
        ConsolePlatform platform = new ConsolePlatform(apiClient, -1, "console");
        Thread console = start(platform);

        await(apiClient.notificationPollStarted);
        input.send("/exit\n");
        console.join(3000);

        assertFalse(console.isAlive());
        assertFalse(output.toString(StandardCharsets.UTF_8).contains("update from chat"));
    }

    @Test
    void notificationListenerStopsWhenPollingIsInterruptedWhileConsoleRuns() throws Exception {
        QueueInputStream input = installInput();
        ByteArrayOutputStream output = installOutput();
        RecordingApiClient apiClient = new RecordingApiClient();
        apiClient.interruptFirstNotificationPoll = true;
        ConsolePlatform platform = new ConsolePlatform(apiClient, -1, "console");
        Thread console = start(platform);

        await(apiClient.listenerInterrupted);
        input.send("/exit\n");
        console.join(3000);

        assertFalse(console.isAlive());
        assertTrue(output.toString(StandardCharsets.UTF_8).contains("До свидания!"));
    }

    @Test
    void stopsLoopWhenAnApiRequestIsInterrupted() throws Exception {
        QueueInputStream input = installInput();
        ByteArrayOutputStream output = installOutput();
        RecordingApiClient apiClient = new RecordingApiClient();
        apiClient.interruptCommand = true;
        ConsolePlatform platform = new ConsolePlatform(apiClient, 5, "tester");
        Thread console = start(platform);

        await(apiClient.notificationPollStarted);
        input.send("/interrupt\n");
        console.join(3000);

        assertFalse(console.isAlive());
        assertTrue(apiClient.listenerInterrupted.await(1, TimeUnit.SECONDS));
        assertFalse(output.toString(StandardCharsets.UTF_8).contains("До свидания!"));
    }

    @Test
    void stopIsSafeBeforeConsoleStarts() {
        new ConsolePlatform(new RecordingApiClient(), 1, "tester").stop();
    }

    private QueueInputStream installInput() {
        QueueInputStream input = new QueueInputStream();
        System.setIn(input);
        return input;
    }

    private ByteArrayOutputStream installOutput() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        System.setOut(new PrintStream(output, true, StandardCharsets.UTF_8));
        return output;
    }

    private static Thread start(ConsolePlatform platform) {
        Thread console = new Thread(platform::start, "console-platform-test");
        console.start();
        return console;
    }

    private static void await(CountDownLatch latch) throws InterruptedException {
        assertTrue(latch.await(2, TimeUnit.SECONDS), "Timed out waiting for console worker");
    }

    private static void awaitOutput(ByteArrayOutputStream output, String text) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (System.nanoTime() < deadline) {
            if (output.toString(StandardCharsets.UTF_8).contains(text)) {
                return;
            }
            Thread.sleep(10);
        }
        assertTrue(output.toString(StandardCharsets.UTF_8).contains(text));
    }

    private static final class RecordingApiClient extends ChatApiClient {
        private final List<String> commands = new ArrayList<>();
        private final List<String> messages = new ArrayList<>();
        private final CountDownLatch notificationPollStarted = new CountDownLatch(1);
        private final CountDownLatch notificationFailureReported = new CountDownLatch(1);
        private final CountDownLatch listenerInterrupted = new CountDownLatch(1);
        private volatile ChatNotification notification;
        private volatile boolean failFirstNotificationPoll;
        private volatile boolean returnEmptyFirstNotification;
        private volatile boolean interruptFirstNotificationPoll;
        private volatile boolean interruptCommand;
        private int notificationPolls;

        private RecordingApiClient() {
            super("http://localhost/");
        }

        @Override
        public ApiResponse command(long userId, String command, String argument)
                throws IOException, InterruptedException {
            if (interruptCommand) {
                throw new InterruptedException("interrupted request");
            }
            if (command.equals("fail")) {
                throw new IOException("API unavailable");
            }
            commands.add(command + ":" + argument);
            return ApiResponse.message("response for " + command);
        }

        @Override
        public ApiResponse sendMessage(long userId, String senderName, String text)
                throws IOException, InterruptedException {
            messages.add(userId + ":" + senderName + ":" + text);
            return ApiResponse.message("message saved");
        }

        @Override
        public Optional<ChatNotification> awaitNotification(long userId) throws IOException, InterruptedException {
            notificationPollStarted.countDown();
            int poll = notificationPolls++;
            if (failFirstNotificationPoll && poll == 0) {
                notificationFailureReported.countDown();
                throw new IOException("notification offline");
            }
            if (interruptFirstNotificationPoll && poll == 0) {
                listenerInterrupted.countDown();
                throw new InterruptedException("notification polling interrupted");
            }
            if (poll == 0 && notification != null) {
                return Optional.of(notification);
            }
            if (poll == 0 && returnEmptyFirstNotification) {
                return Optional.empty();
            }
            try {
                new CountDownLatch(1).await();
                return Optional.empty();
            } catch (InterruptedException e) {
                listenerInterrupted.countDown();
                throw e;
            }
        }
    }

    private static final class QueueInputStream extends InputStream {
        private static final int END = -1;
        private final LinkedBlockingQueue<Integer> bytes = new LinkedBlockingQueue<>();

        void send(String text) {
            for (byte value : text.getBytes(StandardCharsets.UTF_8)) {
                bytes.add(value & 0xff);
            }
        }

        @Override
        public int read() throws IOException {
            try {
                return bytes.take();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Input interrupted", e);
            }
        }

        @Override
        public int read(byte[] target, int offset, int length) throws IOException {
            if (length == 0) {
                return 0;
            }
            int first = read();
            if (first == END) {
                return -1;
            }
            target[offset] = (byte) first;
            int count = 1;
            while (count < length) {
                Integer next = bytes.poll();
                if (next == null) {
                    break;
                }
                if (next == END) {
                    bytes.offer(END);
                    break;
                }
                target[offset + count++] = (byte) (int) next;
            }
            return count;
        }

        @Override
        public void close() {
            bytes.offer(END);
        }
    }
}