package dev.rohith.careerrag.retrieval;

import java.util.Map;

/**
 * A search hit. {@code ranks} records where this chunk ranked in each retriever (e.g. dense=1, keyword=4),
 * which makes it easy to see in the UI why something was retrieved.
 */
public record RetrievedChunk(long chunkId, String sourcePath, String docType, String title, String heading,
                             String content, double score, Map<String, Integer> ranks) {

    public RetrievedChunk withScore(double newScore) {
        return new RetrievedChunk(chunkId, sourcePath, docType, title, heading, content, newScore, ranks);
    }

    public String label() {
        return heading == null || heading.isBlank() ? title : heading;
    }
}
