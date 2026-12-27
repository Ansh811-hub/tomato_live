package com.tomato.tomato_live.support;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI-compatible Chat Completions provider using Java 21 HttpClient.
 * Never hardcodes API keys; returns LlmProviderException when disabled/unconfigured/unavailable.
 */
@Component
public class OpenAiCompatibleLlmProvider implements LlmProvider {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleLlmProvider.class);

    private final SupportProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public OpenAiCompatibleLlmProvider(SupportProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getTimeoutMs()))
                .build();
    }

    @Override
    public LlmResponse chat(List<Map<String, Object>> messages, List<Map<String, Object>> tools) {
        if (!properties.isEnabled() || properties.getApiKey().isBlank()) {
            throw new LlmProviderException("AI support service is temporarily unavailable");
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", properties.getModel());
        body.put("max_tokens", properties.getMaxTokens());
        body.put("temperature", 0.0);
        body.put("messages", messages);
        if (tools != null && !tools.isEmpty()) {
            body.put("tools", tools);
            body.put("tool_choice", "auto");
        }

        String requestJson = objectMapper.writeValueAsString(body);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(properties.getApiUrl()))
                .timeout(Duration.ofMillis(properties.getTimeoutMs()))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + properties.getApiKey())
                .POST(HttpRequest.BodyPublishers.ofString(requestJson))
                .build();

        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new LlmProviderException("AI support service is temporarily unavailable", ex);
        } catch (IOException ex) {
            log.warn("LLM provider request failed: {}", ex.getClass().getSimpleName());
            throw new LlmProviderException("AI support service is temporarily unavailable", ex);
        }

        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            log.warn("LLM provider returned non-2xx status={}", response.statusCode());
            throw new LlmProviderException("AI support service is temporarily unavailable");
        }

        try {
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode message = root.path("choices").path(0).path("message");
            String content = message.has("content") && !message.get("content").isNull()
                    ? message.get("content").asString()
                    : null;

            List<LlmToolCall> toolCalls = new ArrayList<>();
            JsonNode callsNode = message.path("tool_calls");
            if (callsNode.isArray()) {
                for (JsonNode call : callsNode) {
                    String id = call.path("id").asString("");
                    String name = call.path("function").path("name").asString("");
                    String args = call.path("function").path("arguments").asString("{}");
                    toolCalls.add(new LlmToolCall(id, name, args));
                }
            }
            return new LlmResponse(content, toolCalls);
        } catch (RuntimeException ex) {
            log.warn("Failed to parse LLM provider response");
            throw new LlmProviderException("AI support service is temporarily unavailable", ex);
        }
    }
}
