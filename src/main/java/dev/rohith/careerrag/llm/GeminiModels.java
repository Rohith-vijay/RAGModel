package dev.rohith.careerrag.llm;

import com.fasterxml.jackson.databind.JsonNode;
import dev.rohith.careerrag.config.CareerRagProperties;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Google Gemini via its REST API (free tier available from Google AI Studio). */
public class GeminiModels implements ModelProvider {

    private static final int BATCH_SIZE = 50; // API limit is 100 per batchEmbedContents call

    private final RestClient http;
    private final String chatModel;
    private final String embeddingModel;

    public GeminiModels(CareerRagProperties.Gemini cfg, RestClient.Builder builder) {
        this.chatModel = cfg.chatModel();
        this.embeddingModel = cfg.embeddingModel();
        this.http = builder.baseUrl(cfg.baseUrl())
                .defaultHeader("x-goog-api-key", cfg.apiKey())
                .build();
    }

    @Override
    public ChatResult chat(String systemPrompt, String userPrompt, boolean jsonOutput) {
        Map<String, Object> generationConfig = new HashMap<>();
        generationConfig.put("temperature", 0.2);
        if (jsonOutput) generationConfig.put("responseMimeType", "application/json");

        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", systemPrompt))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", userPrompt)))),
                "generationConfig", generationConfig);

        JsonNode res = Retry.withBackoff("gemini.generateContent", () -> http.post()
                .uri("/models/{model}:generateContent", chatModel)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class));

        StringBuilder text = new StringBuilder();
        for (JsonNode part : res.path("candidates").path(0).path("content").path("parts")) {
            if (!part.path("thought").asBoolean(false)) text.append(part.path("text").asText(""));
        }
        JsonNode usage = res.path("usageMetadata");
        return new ChatResult(text.toString(), usage.path("promptTokenCount").asInt(0),
                usage.path("candidatesTokenCount").asInt(0));
    }

    @Override
    public List<float[]> embed(List<String> texts, Task task) {
        String taskType = task == Task.QUERY ? "RETRIEVAL_QUERY" : "RETRIEVAL_DOCUMENT";
        List<float[]> out = new ArrayList<>(texts.size());
        for (int start = 0; start < texts.size(); start += BATCH_SIZE) {
            List<String> batch = texts.subList(start, Math.min(start + BATCH_SIZE, texts.size()));
            List<Map<String, Object>> requests = batch.stream().map(t -> Map.<String, Object>of(
                    "model", "models/" + embeddingModel,
                    "content", Map.of("parts", List.of(Map.of("text", t))),
                    "taskType", taskType,
                    "outputDimensionality", CareerRagProperties.EMBEDDING_DIMENSIONS)).toList();

            JsonNode res = Retry.withBackoff("gemini.batchEmbedContents", () -> http.post()
                    .uri("/models/{model}:batchEmbedContents", embeddingModel)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("requests", requests))
                    .retrieve()
                    .body(JsonNode.class));

            for (JsonNode e : res.path("embeddings")) {
                JsonNode values = e.path("values");
                float[] v = new float[values.size()];
                for (int i = 0; i < v.length; i++) v[i] = (float) values.get(i).asDouble();
                // Truncated (Matryoshka) Gemini embeddings are not unit length; normalise for cosine search.
                out.add(EmbeddingModel.normalize(v));
            }
        }
        if (out.size() != texts.size()) {
            throw new IllegalStateException("Gemini returned " + out.size() + " embeddings for " + texts.size() + " inputs");
        }
        return out;
    }

    @Override
    public String name() {
        return "gemini(" + chatModel + ", " + embeddingModel + ")";
    }
}
