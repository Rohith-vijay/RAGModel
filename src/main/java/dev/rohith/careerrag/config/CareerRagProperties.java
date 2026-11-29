package dev.rohith.careerrag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "careerrag")
public record CareerRagProperties(
        String provider,
        Gemini gemini,
        Ollama ollama,
        Chunking chunking,
        Retrieval retrieval,
        Ingest ingest,
        Eval eval) {

    /** All embedding providers are configured to emit vectors of this size (matches vector(768) in the schema). */
    public static final int EMBEDDING_DIMENSIONS = 768;

    public record Gemini(String apiKey, String baseUrl, String chatModel, String embeddingModel) {}

    public record Ollama(String baseUrl, String chatModel, String embeddingModel) {}

    public record Chunking(String strategy, int maxWords, int overlapWords) {}

    public record Retrieval(int topK, int candidatePool, int rrfK) {}

    public record Ingest(List<String> paths, List<String> includeExtensions, List<String> excludeDirs,
                         List<String> excludeFiles, long maxFileBytes, boolean redactPii) {}

    public record Eval(String goldenSet, String reportDir) {}
}
