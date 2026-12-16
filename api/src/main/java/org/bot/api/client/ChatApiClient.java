package org.bot.api.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.bot.api.dto.ApiError;
import org.bot.api.dto.ApiResponse;
import org.bot.api.dto.ChatNotification;
import org.bot.api.dto.CommandRequest;
import org.bot.api.dto.MessageRequest;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

public class ChatApiClient {
    private final URI baseUri;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public ChatApiClient(String baseUrl) {
        this(URI.create(baseUrl.endsWith("/") ? baseUrl : baseUrl + "/"),
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(), new ObjectMapper());
    }

    public ChatApiClient(URI baseUri, HttpClient httpClient, ObjectMapper objectMapper) {
        this.baseUri = baseUri;
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
    }

    public ApiResponse command(long userId, String command, String argument) throws IOException, InterruptedException {
        return post("api/commands", new CommandRequest(userId, command, argument));
    }

    public ApiResponse sendMessage(long userId, String senderName, String text) throws IOException, InterruptedException {
        return post("api/messages", new MessageRequest(userId, senderName, text));
    }

    public Optional<ChatNotification> awaitNotification(long userId) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(baseUri.resolve("api/notifications?userId=" + userId))
                .timeout(Duration.ofSeconds(30))
                .GET()
                .build();
        HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() == 204) {
            return Optional.empty();
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            ApiError error = objectMapper.readValue(response.body(), ApiError.class);
            throw new IOException("Chat API returned HTTP " + response.statusCode() + ": " + error.error());
        }
        return Optional.of(objectMapper.readValue(response.body(), ChatNotification.class));
    }

    private ApiResponse post(String path, Object body) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(baseUri.resolve(path))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(objectMapper.writeValueAsBytes(body)))
                .build();
        HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            ApiError error = objectMapper.readValue(response.body(), ApiError.class);
            throw new IOException("Chat API returned HTTP " + response.statusCode() + ": " + error.error());
        }
        return objectMapper.readValue(response.body(), ApiResponse.class);
    }
}