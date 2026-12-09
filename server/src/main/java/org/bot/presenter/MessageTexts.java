package org.bot.presenter;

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

               • Нажмите «Найти чат» или отправьте /start, чтобы получить историю.
               • Ответьте одним сообщением — цепочка продолжится для следующего участника.
               • /new создаёт цепочку, /skip ищет другую, /my показывает ваши чаты.

               В каждой цепочке — до 10 сообщений. Для каждого сообщения выбирается случайное имя;
               внутри одной цепочки имена не повторяются.
               """;
    }

    public String newChat() {
        return "Новая цепочка готова. Отправьте первое сообщение — оно запустит анонимную историю.";
    }

    public String skipChat() {
        return "Ищем другую цепочку…";
    }

    public String myChatsEmpty() {
        return "Вы пока не участвовали в чатах. Создайте новый через /new или найдите доступный через /start.";
    }

    public String myChatsHeader() {
        return "Ваши чаты (выберите номер ниже или введите /open <id>):";
    }

    public String randomPseudonymNote() {
        return "Для Вашего сообщения будет выбрано случайное имя. В одной цепочке имена не повторяются.";
    }

    public String pseudonymAssigned(String pseudonym) {
        return "Ваше имя в этой цепочке: " + pseudonym;
    }

    public String chatFull() {
        return "Эта цепочка уже заполнена (10 сообщений). Создайте новую через /new.";
    }

    public String chatNotFound() {
        return "Чат не найден или в нём нет сообщений.";
    }

    public String notParticipated() {
        return "Вы не участвовали в этом чате, просмотр недоступен.";
    }

    public String openUsage() {
        return "Использование: /open <id>";
    }

    public String unknownCommand() {
        return "Не удалось распознать действие. Выберите кнопку меню или отправьте /help.";
    }

    public String noActiveChat() {
        return "Сейчас у Вас нет активной цепочки. Найдите чат через /start или создайте новую через /new.";
    }

    public String noChatsAvailable() {
        return "Пока нет доступных цепочек. Вы можете начать новую через /new.";
    }

    public String messageSaved() {
        return "Ваш ответ добавлен в цепочку.";
    }
}
