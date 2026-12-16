package org.bot;

import com.sun.net.httpserver.HttpServer;
import io.github.cdimascio.dotenv.Dotenv;
import org.bot.api.client.ChatApiClient;
import org.bot.view.TelegramPlatform;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TelegramMainTest {
    @Test
    void mainRejectsMissingTokenWithoutStartingBot() {
        assertThrows(IllegalStateException.class, () -> TelegramMain.main(new String[]{"--token="}));
    }

    @Test
    void launchUsesDotenvValuesStartsPlatformAndRegistersShutdownStop(@TempDir Path tempDir) throws Exception {
        HttpServer apiServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        apiServer.createContext("/api/commands", exchange -> {
            byte[] body = "{\"message\":\"ok\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        apiServer.start();
        try {
            String apiUrl = "http://127.0.0.1:" + apiServer.getAddress().getPort();
            Files.writeString(tempDir.resolve(".env"), "TELEGRAM_BOT_TOKEN=dotenv-token\nCHAT_API_URL="
                    + apiUrl + "\n");
            Dotenv dotenv = Dotenv.configure().directory(tempDir.toString()).load();
            AtomicReference<String> receivedToken = new AtomicReference<>();
            AtomicBoolean started = new AtomicBoolean();
            AtomicBoolean stopped = new AtomicBoolean();
            AtomicReference<Thread> shutdownHook = new AtomicReference<>();

            TelegramMain.launch(dotenv, new String[0], (client, token) -> {
                receivedToken.set(token);
                try {
                    assertEquals("ok", client.command(1, "help", "").message());
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
                return new TelegramPlatform(client, token, null) {
                    @Override
                    public void start() {
                        started.set(true);
                    }

                    @Override
                    public void stop() {
                        stopped.set(true);
                    }
                };
            }, shutdownHook::set);

            assertEquals("dotenv-token", receivedToken.get());
            assertTrue(started.get());
            assertTrue(shutdownHook.get() != null);
            shutdownHook.get().run();
            assertTrue(stopped.get());
        } finally {
            apiServer.stop(0);
        }
    }

    @Test
    void commandLineOptionsOverrideDotenvAndValueUsesFallbacks() throws Exception {
        Dotenv dotenv = Dotenv.configure().ignoreIfMissing().load();
        AtomicReference<String> receivedToken = new AtomicReference<>();
        AtomicBoolean started = new AtomicBoolean();

        TelegramMain.launch(dotenv, new String[]{"--token=cli-token", "--api-url=http://override"},
                (client, token) -> {
                    receivedToken.set(token);
                    return new TelegramPlatform(client, token, null) {
                        @Override
                        public void start() {
                            started.set(true);
                        }
                    };
                }, hook -> { });

        assertEquals("cli-token", receivedToken.get());
        assertTrue(started.get());
        assertEquals("fallback", TelegramMain.value(null, "fallback"));
        assertEquals("fallback", TelegramMain.value(" ", "fallback"));
        assertEquals("configured", TelegramMain.value("configured", "fallback"));
        assertEquals("fallback", TelegramMain.option(new String[0], "--token", "fallback"));
        assertEquals("value", TelegramMain.option(new String[]{"--token=value"}, "--token", "fallback"));
    }

    @Test
    void blankTokenInDotenvIsRejected() {
        Dotenv dotenv = Dotenv.configure().ignoreIfMissing().load();

        assertThrows(IllegalStateException.class,
                () -> TelegramMain.launch(dotenv, new String[]{"--token= "},
                        (client, token) -> { throw new AssertionError("platform must not be created"); },
                        hook -> { }));
    }
}