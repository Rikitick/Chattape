package org.bot.api.dto;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ApiResponseTest {
    @Test
    void messageFactoryCreatesResponseWithGivenText() {
        ApiResponse response = ApiResponse.message("saved");

        assertEquals("saved", response.message());
    }
}