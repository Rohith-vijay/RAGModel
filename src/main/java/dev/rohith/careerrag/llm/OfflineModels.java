package dev.rohith.careerrag.llm;

import dev.rohith.careerrag.config.CareerRagProperties;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.CRC32;

/**
 * No-network fallback used for tests and for running without an API key.
 * Embeddings use the "hashing trick": every token and token-bigram is hashed into one of 768 buckets
 * with a +/- sign, then the vector is L2-normalised. It is a lexical (not semantic) embedding, which makes
 * it a useful baseline to compare real embedding models against in the eval harness.
 */
public class OfflineModels implements ModelProvider {

    @Override
    public ChatResult chat(String systemPrompt, String userPrompt, boolean jsonOutput) {
        String text = jsonOutput ? "{}" : "[offline mode: no LLM configured, showing retrieved evidence only]";
        return new ChatResult(text, 0, 0);
    }

    @Override
    public boolean isGenerative() {
        return false;
    }

    @Override
    public List<float[]> embed(List<String> texts, Task task) {
        List<float[]> out = new ArrayList<>(texts.size());
        for (String t : texts) out.add(hashEmbed(t));
        return out;
    }

    static float[] hashEmbed(String text) {
        int dims = CareerRagProperties.EMBEDDING_DIMENSIONS;
        float[] v = new float[dims];
        String[] tokens = text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+");
        String prev = null;
        for (String tok : tokens) {
            if (tok.length() < 2) continue;
            add(v, tok, 1.0f);
            if (prev != null) add(v, prev + "_" + tok, 0.5f);
            prev = tok;
        }
        return EmbeddingModel.normalize(v);
    }

    private static void add(float[] v, String feature, float weight) {
        CRC32 crc = new CRC32();
        crc.update(feature.getBytes(StandardCharsets.UTF_8));
        long h = crc.getValue();
        int bucket = (int) (h % v.length);
        float sign = ((h >>> 20) & 1) == 0 ? 1f : -1f;
        v[bucket] += sign * weight;
    }

    @Override
    public String name() {
        return "offline(hashing-embeddings, no-llm)";
    }
}
