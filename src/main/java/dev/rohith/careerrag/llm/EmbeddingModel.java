package dev.rohith.careerrag.llm;

import java.util.List;

public interface EmbeddingModel {

    /** Asymmetric models embed documents and queries differently, so callers say which one this is. */
    enum Task { DOCUMENT, QUERY }

    /** Returns one L2-normalised vector per input text, in order. Implementations handle batching. */
    List<float[]> embed(List<String> texts, Task task);

    default float[] embedQuery(String query) {
        return embed(List.of(query), Task.QUERY).getFirst();
    }

    String name();

    static float[] normalize(float[] v) {
        double sum = 0;
        for (float x : v) sum += x * x;
        double norm = Math.sqrt(sum);
        if (norm == 0) return v;
        float[] out = new float[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (float) (v[i] / norm);
        return out;
    }
}
