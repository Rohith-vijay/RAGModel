package dev.rohith.careerrag.chunking;

import dev.rohith.careerrag.ingest.LoadedDocument;

import java.util.List;

public interface Chunker {

    List<Chunk> chunk(LoadedDocument doc);

    String name();

    static int wordCount(String s) {
        String t = s.strip();
        return t.isEmpty() ? 0 : t.split("\\s+").length;
    }

    static Chunker forStrategy(String strategy, int maxWords, int overlapWords) {
        return switch (strategy == null ? "structure" : strategy) {
            case "fixed" -> new FixedSizeChunker(maxWords, overlapWords);
            case "structure" -> new StructureAwareChunker(maxWords, overlapWords);
            default -> throw new IllegalArgumentException("Unknown chunking strategy: " + strategy);
        };
    }
}
