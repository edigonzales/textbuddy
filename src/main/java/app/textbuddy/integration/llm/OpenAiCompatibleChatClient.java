package app.textbuddy.integration.llm;

import app.textbuddy.config.TextbuddyProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.core.JacksonException;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

public final class OpenAiCompatibleChatClient {

    private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final TextbuddyProperties.Llm properties;

    public OpenAiCompatibleChatClient(
            HttpClient httpClient,
            ObjectMapper objectMapper,
            TextbuddyProperties.Llm properties
    ) {
        this.httpClient = Objects.requireNonNull(httpClient);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.properties = Objects.requireNonNull(properties);
    }

    public String completeText(String systemPrompt, String userPrompt) {
        HttpRequest request = buildRequest(systemPrompt, userPrompt);

        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.limiting(
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8), MAX_RESPONSE_BYTES));
            ensureSuccessfulStatus(response.statusCode());

            JsonNode root = objectMapper.readTree(response.body());
            String content = extractMessageContent(root);

            if (content.isBlank()) {
                throw new LlmProviderException("LLM-Provider lieferte keinen Antworttext.");
            }

            return content;
        } catch (JacksonException exception) {
            throw new LlmProviderException("LLM-Antwort konnte nicht gelesen werden.");
        } catch (IOException exception) {
            throw new LlmProviderException("LLM-Antwort konnte nicht gelesen werden.", exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new LlmProviderException("LLM-Anfrage wurde unterbrochen.", exception);
        }
    }

    public JsonNode completeJson(String systemPrompt, String userPrompt) {
        String response = completeText(systemPrompt, userPrompt);

        try {
            return parseEmbeddedJson(response);
        } catch (JacksonException exception) {
            throw new LlmProviderException("LLM-Antwort enthielt kein gültiges JSON.");
        }
    }

    private HttpRequest buildRequest(String systemPrompt, String userPrompt) {
        String jsonBody = toJson(new ChatCompletionRequest(
                properties.getModel(),
                List.of(
                        new ChatMessage("system", normalize(systemPrompt)),
                        new ChatMessage("user", normalize(userPrompt))
                ),
                properties.normalizedTemperature(),
                false
        ));

        Duration timeout = properties.normalizedTimeout();
        String endpoint = properties.normalizedBaseUrl() + "/chat/completions";

        return HttpRequest.newBuilder()
                .uri(java.net.URI.create(endpoint))
                .timeout(timeout)
                .header("Authorization", "Bearer " + properties.getApiKey())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                .build();
    }

    private void ensureSuccessfulStatus(int statusCode) {
        if (statusCode < 400) {
            return;
        }

        String message = switch (statusCode) {
            case 401, 403 -> "LLM-Provider lehnt die Anmeldedaten ab.";
            case 429 -> "LLM-Provider hat das Rate Limit erreicht.";
            default -> statusCode >= 500
                    ? "LLM-Provider ist momentan nicht verfügbar."
                    : "LLM-Provider antwortete mit HTTP " + statusCode + ".";
        };

        throw new LlmProviderException(message);
    }

    private String extractMessageContent(JsonNode root) throws IOException {
        JsonNode choice = root.path("choices").path(0);
        String reason = choice.path("finish_reason").asString("");
        if ("length".equals(reason) || "content_filter".equals(reason)) {
            throw new LlmProviderException("LLM-Provider lieferte eine unvollständige Antwort.");
        }
        return extractContentValue(choice.path("message").path("content"));
    }

    private String extractContentValue(JsonNode contentNode) throws IOException {
        if (contentNode == null || contentNode.isMissingNode() || contentNode.isNull()) {
            return "";
        }

        if (contentNode.isString()) {
            return contentNode.asString("");
        }

        if (contentNode.isArray()) {
            StringBuilder builder = new StringBuilder();

            for (JsonNode element : contentNode) {
                if (element.isString()) {
                    builder.append(element.asString(""));
                    continue;
                }

                JsonNode textNode = element.path("text");
                if (textNode.isString()) {
                    builder.append(textNode.asString(""));
                }
            }

            return builder.toString();
        }

        throw new IOException("Unbekanntes LLM-Content-Format.");
    }

    private JsonNode parseEmbeddedJson(String response) {
        String json = response.strip();
        if (json.startsWith("```") && json.endsWith("```")) {
            json = stripCodeFence(json);
        }
        return objectMapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(json);
    }

    private String stripCodeFence(String value) {
        String normalized = value;

        if (normalized.startsWith("```json")) {
            normalized = normalized.substring("```json".length()).trim();
        } else if (normalized.startsWith("```")) {
            normalized = normalized.substring(3).trim();
        }

        if (normalized.endsWith("```")) {
            normalized = normalized.substring(0, normalized.length() - 3).trim();
        }

        return normalized;
    }

    private String toJson(ChatCompletionRequest payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JacksonException exception) {
            throw new IllegalStateException("LLM-Request konnte nicht serialisiert werden.", exception);
        }
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim();
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record ChatCompletionRequest(
            String model,
            List<ChatMessage> messages,
            double temperature,
            boolean stream
    ) {
    }

    private record ChatMessage(String role, String content) {
    }

}
