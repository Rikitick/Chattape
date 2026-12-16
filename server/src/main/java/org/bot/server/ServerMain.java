package org.bot.server;

import io.github.cdimascio.dotenv.Dotenv;
import org.bot.presenter.ChatPresenter;
import org.bot.repository.HibernateChatRepository;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;

public final class ServerMain {
    private ServerMain() {
    }

    public static void main(String[] args) throws Exception {
        Dotenv dotenv = Dotenv.configure().ignoreIfMissing().load();
        String port = option(args, "--port", dotenv.get("PORT"));
        String host = option(args, "--host", dotenv.get("SERVER_HOST"));
        String databaseUrl = option(args, "--database", dotenv.get("CHAT_DB_URL"));
        boolean once = java.util.Arrays.asList(args).contains("--once");
        run(port, host, databaseUrl, HibernateChatRepository::new, ServerMain::createServer,
            Runtime.getRuntime()::addShutdownHook, once ? () -> { } : ServerMain::awaitShutdown);
    }

    static void launch(Dotenv dotenv,
                       Function<String, HibernateChatRepository> repositoryFactory,
                       BiFunction<InetSocketAddress, ChatPresenter, ChatHttpServer> serverFactory,
                       Consumer<Thread> shutdownHookRegistrar,
                       Runnable awaitShutdown) {
        run(dotenv.get("PORT"), dotenv.get("SERVER_HOST"), dotenv.get("CHAT_DB_URL"),
                repositoryFactory, serverFactory, shutdownHookRegistrar, awaitShutdown);
    }

    static ChatHttpServer createServer(InetSocketAddress address, ChatPresenter presenter) {
        try {
            return new ChatHttpServer(address, presenter);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to create chat HTTP server", e);
        }
    }

    static void awaitShutdown() {
        awaitShutdown(new CountDownLatch(1));
    }

    static void awaitShutdown(CountDownLatch shutdownSignal) {
        try {
            shutdownSignal.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static void run(String portValue, String hostValue, String databaseUrlValue,
                    java.util.function.Function<String, HibernateChatRepository> repositoryFactory,
                    BiFunction<InetSocketAddress, ChatPresenter, ChatHttpServer> serverFactory,
                    Consumer<Thread> shutdownHookRegistrar, Runnable awaitShutdown) {
        int port = Integer.parseInt(value(portValue, "8080"));
        String host = value(hostValue, "127.0.0.1");
        String databaseUrl = value(databaseUrlValue, "jdbc:sqlite:./chattape.db");
        HibernateChatRepository repository = repositoryFactory.apply(databaseUrl);
        ChatHttpServer server = serverFactory.apply(new InetSocketAddress(host, port), new ChatPresenter(repository));
        AtomicBoolean closed = new AtomicBoolean();
        Runnable closeResources = () -> {
            if (closed.compareAndSet(false, true)) {
                server.close();
                repository.close();
            }
        };
        shutdownHookRegistrar.accept(new Thread(closeResources));
        server.start();
        System.out.println("Chattape API is listening on port " + server.getPort());
        try {
            awaitShutdown.run();
        } finally {
            closeResources.run();
        }
    }

    static String value(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String option(String[] args, String optionName, String fallback) {
        String prefix = optionName + "=";
        for (String arg : args) {
            if (arg.startsWith(prefix)) {
                return arg.substring(prefix.length());
            }
        }
        return fallback;
    }
}