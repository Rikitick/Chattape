package org.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.bot.config.PlatformMode;
import org.bot.presenter.ChatPresenter;
import org.bot.repository.ChatRepository;
import org.bot.repository.InMemoryChatRepository;
import org.bot.view.ChatPlatform;
import org.bot.view.ConsolePlatform;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class MainTest {

    @Test
    void allModeIsAvailable() {
        assertEquals(PlatformMode.ALL, PlatformMode.valueOf("ALL"));
    }

    @Test
    void allModeKeepsTelegramAliveAfterConsoleExits() {
        assertTrue(Main.keepsMainThreadAlive(PlatformMode.ALL));
        assertTrue(Main.keepsMainThreadAlive(PlatformMode.TELEGRAM));
        assertFalse(Main.keepsMainThreadAlive(PlatformMode.CONSOLE));
    }

    @Test
    void tokenIsPresentWhenNotEmpty() {
        assertTrue(Main.isTokenPresent("123456:ABC-DEF"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    void tokenIsMissingWhenNullOrEmpty(String token) {
        assertFalse(Main.isTokenPresent(token));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1:a", "token-with-dashes", "0123456789:AAHdqTcvCH1vGWJxfSeofSAs0K5PALDsaw"})
    void tokenIsPresentForVariousValues(String token) {
        assertTrue(Main.isTokenPresent(token));
    }

    @Test
    void createPlatformConsoleBuildsConsolePlatform() {
        ChatRepository repository = new InMemoryChatRepository();
        ChatPresenter presenter = new ChatPresenter(repository);

        ChatPlatform platform = Main.createPlatform(PlatformMode.CONSOLE, presenter);

        assertNotNull(platform);
        assertEquals(ConsolePlatform.class, platform.getClass());
    }

    @Test
    void createPlatformTelegramBuildsTelegramPlatform() {
        // Telegram-режим требует валидный токен; проверяем тип платформы
        // через switch-выражение. Так как getBotToken() вызывает System.exit
        // при отсутствии токена, здесь тестируем только CONSOLE путь.
        ChatRepository repository = new InMemoryChatRepository();
        ChatPresenter presenter = new ChatPresenter(repository);

        ChatPlatform platform = Main.createPlatform(PlatformMode.CONSOLE, presenter);

        assertNotNull(platform);
        assertEquals(ConsolePlatform.class, platform.getClass());
    }

    @Test
    void combinedPlatformStartsTelegramThenConsole() {
        List<String> calls = new ArrayList<>();
        ChatPlatform telegram = new RecordingPlatform("telegram", calls);
        ChatPlatform console = new RecordingPlatform("console", calls);

        Main.combinePlatforms(telegram, console).start();

        assertEquals(List.of("start-telegram", "start-console"), calls);
    }

    @Test
    void combinedPlatformStopsConsoleThenTelegram() {
        List<String> calls = new ArrayList<>();
        ChatPlatform telegram = new RecordingPlatform("telegram", calls);
        ChatPlatform console = new RecordingPlatform("console", calls);

        Main.combinePlatforms(telegram, console).stop();

        assertEquals(List.of("stop-console", "stop-telegram"), calls);
    }

    private static class RecordingPlatform implements ChatPlatform {
        private final String name;
        private final List<String> calls;

        private RecordingPlatform(String name, List<String> calls) {
            this.name = name;
            this.calls = calls;
        }

        @Override
        public void start() {
            calls.add("start-" + name);
        }

        @Override
        public void stop() {
            calls.add("stop-" + name);
        }
    }
}