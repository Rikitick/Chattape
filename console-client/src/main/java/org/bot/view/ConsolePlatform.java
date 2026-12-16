package org.bot.view;

import org.bot.api.client.ChatApiClient;
import org.bot.api.command.ChatCommand;
import org.bot.api.dto.ApiResponse;

import java.io.IOException;
import java.util.Scanner;

/**
 * Консольный HTTP-клиент.
 */
public class ConsolePlatform {

    private final ChatApiClient apiClient;
    private final long userId;
    private final String senderName;
    private volatile boolean running = false;
    private Thread notificationListener;

    public ConsolePlatform(ChatApiClient apiClient, long userId, String senderName) {
        this.apiClient = apiClient;
        this.userId = userId;
        this.senderName = senderName;
    }

    public void start() {
        running = true;
        startNotificationListener();
        Scanner scanner = new Scanner(System.in);
        System.out.println("=== Анонимная Чат-Рулетка (Консольный режим) ===");
        System.out.println("Введите /" + ChatCommand.HELP.commandName()
                + " для списка команд. Для выхода — /exit\n");

        while (running) {
            System.out.print("> ");
            String input = scanner.nextLine().trim();

            if (input.isEmpty()) {
                continue;
            }

            if (input.equals("/exit")) {
                running = false;
                System.out.println("До свидания!");
                break;
            }

            try {
                ApiResponse result;
                if (input.startsWith("/")) {
                    int separator = input.indexOf(' ');
                    String command = separator < 0 ? input.substring(1) : input.substring(1, separator);
                    String argument = separator < 0 ? "" : input.substring(separator + 1).trim();
                    result = apiClient.command(userId, command, argument);
                } else {
                    result = apiClient.sendMessage(userId, senderName, input);
                }
                System.out.println(result.message());
            } catch (IOException e) {
                System.out.println("Не удалось связаться с сервером: " + e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                running = false;
            }
            System.out.println();
        }

        stop();
        scanner.close();
    }

    public void stop() {
        running = false;
        if (notificationListener != null) {
            notificationListener.interrupt();
        }
    }

    private void startNotificationListener() {
        notificationListener = new Thread(() -> {
            while (running && !Thread.currentThread().isInterrupted()) {
                try {
                    apiClient.awaitNotification(userId).ifPresent(notification -> {
                        synchronized (System.out) {
                            System.out.println("\n" + notification.text());
                            System.out.print("> ");
                        }
                    });
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (IOException e) {
                    System.out.println("Не удалось получить уведомление: " + e.getMessage());
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        }, "console-chat-notifications-" + userId);
        notificationListener.setDaemon(true);
        notificationListener.start();
    }
}
