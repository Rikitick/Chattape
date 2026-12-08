package org.bot;

import io.github.cdimascio.dotenv.Dotenv;
import org.bot.api.client.ChatApiClient;
import org.bot.view.TelegramPlatform;

import java.util.function.BiFunction;
import java.util.function.Consumer;

public final class TelegramMain {
    private TelegramMain() {
    }

    public static void main(String[] args) {
        Dotenv dotenv = Dotenv.configure().ignoreIfMissing().load();
        launch(dotenv, args, TelegramPlatform::new, Runtime.getRuntime()::addShutdownHook);
    }

    static void launch(Dotenv dotenv, String[] args,
                       BiFunction<ChatApiClient, String, TelegramPlatform> platformFactory,
                       Consumer<Thread> shutdownHookRegistrar) {
        String token = value(option(args, "--token", dotenv.get("TELEGRAM_BOT_TOKEN")), null);
        if (token == null) {
            throw new IllegalStateException("TELEGRAM_BOT_TOKEN is required");
        }
        String apiUrl = value(option(args, "--api-url", dotenv.get("CHAT_API_URL")), "http://localhost:8080");
        TelegramPlatform platform = platformFactory.apply(new ChatApiClient(apiUrl), token);
        platform.start();
        shutdownHookRegistrar.accept(new Thread(platform::stop));
    }

    static String option(String[] args, String optionName, String fallback) {
        String prefix = optionName + "=";
        for (String arg : args) {
            if (arg.startsWith(prefix)) {
                return arg.substring(prefix.length());
            }
        }
        return fallback;
    }

    static String value(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}