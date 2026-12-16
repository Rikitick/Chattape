package org.bot.server;

import org.bot.api.command.ChatCommand;
import org.bot.api.dto.CommandRequest;
import org.bot.presenter.ChatPresenter;

import java.util.Map;
import java.util.function.BiFunction;

final class ChatCommandDispatcher {
    private final ChatPresenter presenter;
    private final Map<ChatCommand, BiFunction<Long, String, String>> handlers;

    ChatCommandDispatcher(ChatPresenter presenter) {
        this.presenter = presenter;
        this.handlers = Map.of(
                ChatCommand.START, (userId, argument) -> presenter.handleStart(userId),
                ChatCommand.HELP, (userId, argument) -> presenter.handleHelp(),
                ChatCommand.NEW, (userId, argument) -> presenter.handleNew(userId),
                ChatCommand.SKIP, (userId, argument) -> presenter.handleSkip(userId),
                ChatCommand.MY, (userId, argument) -> presenter.handleMy(userId),
                ChatCommand.OPEN, (userId, argument) -> presenter.handleOpen(userId, argument));
        if (handlers.size() != ChatCommand.values().length) {
            throw new IllegalStateException("A handler must be registered for every chat command");
        }
    }

    String dispatch(CommandRequest request) {
        String argument = request.argument() == null ? "" : request.argument();
        return ChatCommand.fromName(request.command())
                .map(handlers::get)
                .map(handler -> handler.apply(request.userId(), argument))
                .orElseGet(presenter::handleUnknownCommand);
    }
}