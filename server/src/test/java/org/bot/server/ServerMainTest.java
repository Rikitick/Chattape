package org.bot.server;

import io.github.cdimascio.dotenv.Dotenv;
import org.bot.presenter.ChatPresenter;
import org.bot.repository.HibernateChatRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerMainTest {
    @Test
    void mainStartsAndClosesServerInOneShotMode(@TempDir Path tempDir) throws Exception {
        PrintStream originalOutput = System.out;
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        System.setOut(new PrintStream(output, true, java.nio.charset.StandardCharsets.UTF_8));
        try {
            ServerMain.main(new String[]{
                    "--port=0",
                    "--database=jdbc:sqlite:" + tempDir.resolve("main-entrypoint.db"),
                    "--once"
            });
        } finally {
            System.setOut(originalOutput);
        }

        assertTrue(output.toString(java.nio.charset.StandardCharsets.UTF_8)
                .contains("Chattape API is listening on port "));
    }

    @Test
    void mainStopsNormallyWhenItsShutdownWaitIsInterrupted(@TempDir Path tempDir) throws Exception {
        PrintStream originalOutput = System.out;
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        System.setOut(new PrintStream(output, true, StandardCharsets.UTF_8));
        Thread serverMain = new Thread(() -> {
            try {
                ServerMain.main(new String[]{
                        "--port=0",
                        "--database=jdbc:sqlite:" + tempDir.resolve("main-blocking.db")
                });
            } catch (Throwable e) {
                failure.set(e);
            }
        });
        try {
            serverMain.start();
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
            while (!output.toString(StandardCharsets.UTF_8).contains("Chattape API is listening on port ")
                    && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertTrue(output.toString(StandardCharsets.UTF_8).contains("Chattape API is listening on port "));
            serverMain.interrupt();
            serverMain.join(3000);
        } finally {
            if (serverMain.isAlive()) {
                serverMain.interrupt();
                serverMain.join(3000);
            }
            System.setOut(originalOutput);
        }

        assertTrue(!serverMain.isAlive());
        assertEquals(null, failure.get());
    }

    @Test
    void appliesDefaultsStartsServerAndClosesResourcesFromShutdownHook(@TempDir Path tempDir) {
        String databaseUrl = "jdbc:sqlite:" + tempDir.resolve("main.db");
        AtomicReference<HibernateChatRepository> repositoryRef = new AtomicReference<>();
        AtomicReference<ChatHttpServer> serverRef = new AtomicReference<>();
        AtomicReference<Thread> shutdownHook = new AtomicReference<>();
        AtomicBoolean awaited = new AtomicBoolean();
        AtomicInteger resolvedPort = new AtomicInteger(-1);

        ServerMain.run(null, null, null,
                url -> {
                    assertEquals("jdbc:sqlite:./chattape.db", url);
                    HibernateChatRepository repository = new HibernateChatRepository(databaseUrl);
                    repositoryRef.set(repository);
                    return repository;
                },
                (address, presenter) -> {
                    assertEquals("127.0.0.1", address.getHostString());
                    assertEquals(8080, address.getPort());
                    ChatHttpServer server = ServerMain.createServer(new InetSocketAddress("127.0.0.1", 0), presenter);
                    serverRef.set(server);
                    resolvedPort.set(server.getPort());
                    return server;
                },
                shutdownHook::set,
                () -> awaited.set(true));

        assertTrue(awaited.get());
        assertTrue(resolvedPort.get() > 0);
        assertNotNull(shutdownHook.get());
        shutdownHook.get().run();
        assertThrows(Exception.class, () -> repositoryRef.get().createChat());
        assertNotNull(serverRef.get());
    }

    @Test
    void usesProvidedConfigurationValues(@TempDir Path tempDir) {
        String databaseUrl = "jdbc:sqlite:" + tempDir.resolve("custom.db");
        AtomicReference<Thread> shutdownHook = new AtomicReference<>();
        AtomicBoolean awaited = new AtomicBoolean();

        ServerMain.run("0", "localhost", databaseUrl,
                HibernateChatRepository::new,
                ServerMain::createServer,
                shutdownHook::set,
                () -> awaited.set(true));

        assertTrue(awaited.get());
        assertNotNull(shutdownHook.get());
        shutdownHook.get().run();
    }

    @Test
    void valueFallsBackForNullOrBlankInput() {
        assertEquals("fallback", ServerMain.value(null, "fallback"));
        assertEquals("fallback", ServerMain.value(" ", "fallback"));
        assertEquals("configured", ServerMain.value("configured", "fallback"));
    }

    @Test
    void invalidPortFailsBeforeOpeningRepository() {
        AtomicBoolean repositoryOpened = new AtomicBoolean();

        assertThrows(NumberFormatException.class, () -> ServerMain.run("not-a-port", null, null,
                url -> {
                    repositoryOpened.set(true);
                    return new HibernateChatRepository("jdbc:sqlite::memory:");
                },
                ServerMain::createServer,
                hook -> { }, () -> { }));

        assertTrue(!repositoryOpened.get());
    }

    @Test
    void launchReadsConfigurationFromDotenv(@TempDir Path tempDir) throws Exception {
        String databaseUrl = "jdbc:sqlite:" + tempDir.resolve("dotenv.db");
        Files.writeString(tempDir.resolve(".env"), "PORT=0\nSERVER_HOST=127.0.0.1\nCHAT_DB_URL="
                + databaseUrl + "\n");
        Dotenv dotenv = Dotenv.configure().directory(tempDir.toString()).load();
        AtomicReference<Thread> shutdownHook = new AtomicReference<>();
        AtomicBoolean awaited = new AtomicBoolean();

        ServerMain.launch(dotenv, url -> {
                    assertEquals(databaseUrl, url);
                    return new HibernateChatRepository(url);
                },
                (address, presenter) -> {
                    assertEquals(0, address.getPort());
                    assertEquals("127.0.0.1", address.getHostString());
                    return ServerMain.createServer(address, presenter);
                },
                shutdownHook::set,
                () -> awaited.set(true));

        assertTrue(awaited.get());
        assertNotNull(shutdownHook.get());
        shutdownHook.get().run();
    }

    @Test
    void serverFactoryWrapsBindFailures() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            InetSocketAddress occupiedAddress = new InetSocketAddress("127.0.0.1", socket.getLocalPort());

            assertThrows(IllegalStateException.class,
                    () -> ServerMain.createServer(occupiedAddress, new ChatPresenter(
                            new org.bot.repository.InMemoryChatRepository())));
        }
    }

    @Test
    void shutdownWaitReturnsWithInterruptRestored() throws InterruptedException {
        AtomicBoolean interruptRestored = new AtomicBoolean();
        Thread waiter = new Thread(() -> {
            ServerMain.awaitShutdown();
            interruptRestored.set(Thread.currentThread().isInterrupted());
        });
        waiter.start();
        waiter.interrupt();
        waiter.join(2000);

        assertTrue(!waiter.isAlive());
        assertTrue(interruptRestored.get());
    }

    @Test
    void shutdownWaitReturnsWhenSignalIsReleased() throws InterruptedException {
        CountDownLatch shutdownSignal = new CountDownLatch(1);
        Thread waiter = new Thread(() -> ServerMain.awaitShutdown(shutdownSignal));
        waiter.start();
        shutdownSignal.countDown();
        waiter.join(2000);

        assertTrue(!waiter.isAlive());
    }
}