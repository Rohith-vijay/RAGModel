package dev.rohith.careerrag.llm;

import com.fasterxml.jackson.databind.JsonNode;
import dev.rohith.careerrag.config.CareerRagProperties;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Fully local models through Ollama. nomic-embed-text produces 768-dim vectors, matching the schema. */
public class OllamaModels implements ModelProvider {

    private static final int BATCH_SIZE = 32;

    private final RestClient http;
    private final String chatModel;
    private final String embeddingModel;

    public OllamaModels(CareerRagProperties.Ollama cfg, RestClient.Builder builder) {
        this.chatModel = cfg.chatModel();
        this.embeddingModel = cfg.embeddingModel();
        this.http = builder.baseUrl(cfg.baseUrl()).build();
    }

    @Override
    public ChatResult chat(String systemPrompt, String userPrompt, boolean jsonOutput) {
        Map<String, Object> body = new HashMap<>();
        body.put("model", chatModel);
        body.put("stream", false);
        body.put("options", Map.of("temperature", 0.2));
        body.put("messages", List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userPrompt)));
        if (jsonOutput) body.put("format", "json");

        JsonNode res = Retry.withBackoff("ollama.chat", () -> http.post().uri("/api/chat")
                .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode.class));
        return new ChatResult(res.path("message").path("content").asText(""),
                res.path("prompt_eval_count").asInt(0), res.path("eval_count").asInt(0));
    }

    @Override
    public List<float[]> embed(List<String> texts, Task task) {
        // nomic-embed-text is trained with task prefixes; using them measurably improves retrieval.
        String prefix = task == Task.QUERY ? "search_query: " : "search_document: ";
        List<float[]> out = new ArrayList<>(texts.size());
        for (int start = 0; start < texts.size(); start += BATCH_SIZE) {
            List<String> batch = texts.subList(start, Math.min(start + BATCH_SIZE, texts.size()))
                    .stream().map(t -> prefix + t).toList();
            JsonNode res = Retry.withBackoff("ollama.embed", () -> http.post().uri("/api/embed")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("model", embeddingModel, "input", batch))
                    .retrieve().body(JsonNode.class));
            for (JsonNode e : res.path("embeddings")) {
                float[] v = new float[e.size()];
                for (int i = 0; i < v.length; i++) v[i] = (float) e.get(i).asDouble();
                if (v.length != CareerRagProperties.EMBEDDING_DIMENSIONS) {
                    throw new IllegalStateException("Embedding model " + embeddingModel + " returned " + v.length
                            + " dims; the schema expects " + CareerRagProperties.EMBEDDING_DIMENSIONS);
                }
                out.add(EmbeddingModel.normalize(v));
            }
        }
        return out;
    }

    @Override
    public String name() {
        return "ollama(" + chatModel + ", " + embeddingModel + ")";
    }
}
