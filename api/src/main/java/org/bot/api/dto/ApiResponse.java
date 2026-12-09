package org.bot.api.dto;

public record ApiResponse(String message) {
    public static ApiResponse message(String message) {
        return new ApiResponse(message);
    }
}