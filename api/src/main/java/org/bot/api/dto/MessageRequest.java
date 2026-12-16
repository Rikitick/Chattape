package org.bot.api.dto;

public record MessageRequest(long userId, String senderName, String text) {
}