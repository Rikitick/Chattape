package org.bot.api.command;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatCommandTest {
    @Test
    void everyCommandCanBeResolvedFromItsApiName() {
        for (ChatCommand command : ChatCommand.values()) {
            assertEquals(command, ChatCommand.fromName(command.commandName()).orElseThrow());
        }
    }

    @Test
    void unknownAndMissingNamesAreNotResolved() {
        assertTrue(ChatCommand.fromName("unknown").isEmpty());
        assertTrue(ChatCommand.fromName(null).isEmpty());
    }
}