package dev.rohith.careerrag.chunking;

public record Chunk(int index, String heading, String content) {

    public int wordCount() {
        return Chunker.wordCount(content);
    }
}
