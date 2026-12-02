package org.bot;

import org.bot.config.PlatformMode;
import org.bot.presenter.ChatPresenter;
import org.bot.repository.HibernateChatRepository;
import org.bot.view.ChatPlatform;
import org.bot.view.ConsolePlatform;
import org.bot.view.TelegramPlatform;

import io.github.cdimascio.dotenv.Dotenv;

/**
 * Точка входа в приложение
 *
 * Переключение платформы через аргумент командной строки:
 *   mvn exec:java -Dexec.mainClass=org.bot.Main -Dexec.args=CONSOLE
 *   mvn exec:java -Dexec.mainClass=org.bot.Main -Dexec.args=TELEGRAM
 *   mvn exec:java -Dexec.mainClass=org.bot.Main -Dexec.args=BOTH
 */
public class Main {
    private static final PlatformMode MODE = PlatformMode.TELEGRAM;

    public static void main(String[] args) {
        PlatformMode mode = args.length > 0 ? PlatformMode.valueOf(args[0].toUpperCase()) : MODE;

        try (HibernateChatRepository repository = new HibernateChatRepository()) {
            ChatPresenter presenter = new ChatPresenter(repository);
            ChatPlatform platform = createPlatform(mode, presenter);

            try {
                platform.start();
                if (keepsMainThreadAlive(mode)) {
                    Thread.currentThread().join();
                }
            } finally {
                platform.stop();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static ChatPlatform createPlatform(PlatformMode mode, ChatPresenter presenter) {
        return switch (mode) {
            case CONSOLE -> new ConsolePlatform(presenter);
            case TELEGRAM -> {
                String botToken = getBotToken();
                yield new TelegramPlatform(presenter, botToken);
            }
            case ALL -> createBothPlatforms(presenter);
        };
    }

    private static ChatPlatform createBothPlatforms(ChatPresenter presenter) {
        ChatPlatform telegram = new TelegramPlatform(presenter, getBotToken());
        ChatPlatform console = new ConsolePlatform(presenter, Long.MIN_VALUE, "console_user");

        return combinePlatforms(telegram, console);
    }

    static ChatPlatform combinePlatforms(ChatPlatform telegram, ChatPlatform console) {
        return new ChatPlatform() {
            @Override
            public void start() {
                telegram.start();
                console.start();
            }

            @Override
            public void stop() {
                console.stop();
                telegram.stop();
            }
        };
    }

    static boolean keepsMainThreadAlive(PlatformMode mode) {
        return mode == PlatformMode.TELEGRAM || mode == PlatformMode.ALL;
    }

    static String getBotToken() {
        Dotenv dotenv = Dotenv.configure().ignoreIfMissing().load();
        String botToken = dotenv.get("TELEGRAM_BOT_TOKEN");
        if (botToken == null || botToken.isEmpty()) {
            System.err.println("Ошибка: TELEGRAM_BOT_TOKEN не найден в .env файле!");
            System.exit(1);
        }
        return botToken;
    }

    static boolean isTokenPresent(String botToken) {
        return botToken != null && !botToken.isEmpty();
    }
}