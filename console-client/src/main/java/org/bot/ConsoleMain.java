package org.bot;

import io.github.cdimascio.dotenv.Dotenv;
import org.bot.api.client.ChatApiClient;
import org.bot.view.ConsolePlatform;

public final class ConsoleMain {
    private ConsoleMain() {
    }

    public static void main(String[] args) {
        Dotenv dotenv = Dotenv.configure().ignoreIfMissing().load();
        String apiUrl = value(argument(args, 0), value(dotenv.get("CHAT_API_URL"), "http://localhost:8080"));
        long userId = Long.parseLong(value(argument(args, 1), value(dotenv.get("CONSOLE_USER_ID"), "-1")));
        String senderName = value(argument(args, 2), value(dotenv.get("CONSOLE_USER_NAME"), "console_user"));
        new ConsolePlatform(new ChatApiClient(apiUrl), userId, senderName).start();
    }

    static String argument(String[] args, int index) {
        return index < args.length ? args[index] : null;
    }

    static String value(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}