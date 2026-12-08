package org.bot.api.dto;

public record CommandRequest(long userId, String command, String argument) {
}