package org.bot.presenter;

import org.bot.api.command.ChatCommand;

/**
 * Централизованные тексты сообщений для пользователя
 */
public class MessageTexts {

    public String startMessage() {
        return """
               Привет! Это анонимная чат-рулетка: Вы продолжаете цепочки сообщений, отвечая на истории других участников.

               Выберите чат или создайте новую цепочку.
               """;
    }

    public String helpMessage() {
        return """
               Как пользоваться

               • Нажмите «Найти чат» или отправьте /%s, чтобы получить историю.
               • Ответьте одним сообщением — цепочка продолжится для следующего участника.
               • /%s создаёт цепочку, /%s ищет другую, /%s показывает ваши чаты.

               В каждой цепочке — до 10 сообщений. Для каждого сообщения выбирается случайное имя;
               внутри одной цепочки имена не повторяются.
               """.formatted(ChatCommand.START.commandName(), ChatCommand.NEW.commandName(),
                        ChatCommand.SKIP.commandName(), ChatCommand.MY.commandName());
    }

    public String newChat() {
        return "Новая цепочка готова. Отправьте первое сообщение — оно запустит анонимную историю.";
    }

    public String skipChat() {
        return "Ищем другую цепочку…";
    }

    public String myChatsEmpty() {
        return "Вы пока не участвовали в чатах. Создайте новый через " + command(ChatCommand.NEW)
                + " или найдите доступный через " + command(ChatCommand.START) + ".";
    }

    public String myChatsHeader() {
        return "Ваши чаты (выберите номер ниже или введите " + command(ChatCommand.OPEN) + " <id>):";
    }

    public String randomPseudonymNote() {
        return "Для Вашего сообщения будет выбрано случайное имя. В одной цепочке имена не повторяются.";
    }

    public String pseudonymAssigned(String pseudonym) {
        return "Ваше имя в этой цепочке: " + pseudonym;
    }

    public String chatFull() {
        return "Эта цепочка уже заполнена (10 сообщений). Создайте новую через " + command(ChatCommand.NEW) + ".";
    }

    public String chatNotFound() {
        return "Чат не найден или в нём нет сообщений.";
    }

    public String notParticipated() {
        return "Вы не участвовали в этом чате, просмотр недоступен.";
    }

    public String openUsage() {
        return "Использование: " + command(ChatCommand.OPEN) + " <id>";
    }

    public String unknownCommand() {
        return "Не удалось распознать действие. Выберите кнопку меню или отправьте "
                + command(ChatCommand.HELP) + ".";
    }

    public String noActiveChat() {
        return "Сейчас у Вас нет активной цепочки. Найдите чат через " + command(ChatCommand.START)
                + " или создайте новую через " + command(ChatCommand.NEW) + ".";
    }

    public String noChatsAvailable() {
        return "Пока нет доступных цепочек. Вы можете начать новую через " + command(ChatCommand.NEW) + ".";
    }

    private static String command(ChatCommand command) {
        return "/" + command.commandName();
    }

    public String messageSaved() {
        return "Ваш ответ добавлен в цепочку.";
    }
}
