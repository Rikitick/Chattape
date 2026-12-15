package org.bot.api.command;

import java.util.Arrays;
import java.util.Optional;

public enum ChatCommand {
    START("start"),
    HELP("help"),
    NEW("new"),
    SKIP("skip"),
    MY("my"),
    OPEN("open");

    private final String commandName;

    ChatCommand(String commandName) {
        this.commandName = commandName;
    }

    public String commandName() {
        return commandName;
    }

    public static Optional<ChatCommand> fromName(String commandName) {
        if (commandName == null) {
            return Optional.empty();
        }
        return Arrays.stream(values())
                .filter(command -> command.commandName.equals(commandName))
                .findFirst();
    }
}