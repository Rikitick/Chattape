package org.bot.view;

/**
 * Интерфейс платформы
 */
public interface ChatPlatform {

    /** Запустить цикл обработки событий платформы (блокирующий). */
    void start();

    /** Корректно остановить платформу. */
    void stop();
}
