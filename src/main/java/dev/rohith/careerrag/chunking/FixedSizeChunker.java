package dev.rohith.careerrag.chunking;

import dev.rohith.careerrag.ingest.LoadedDocument;

import java.util.ArrayList;
import java.util.List;

/**
 * Baseline strategy: a sliding window of whole lines, about maxWords long, where each window repeats
 * roughly overlapWords from the end of the previous one. Ignores document structure entirely.
 */
public class FixedSizeChunker implements Chunker {

    private final int maxWords;
    private final int overlapWords;

    public FixedSizeChunker(int maxWords, int overlapWords) {
        if (maxWords <= 0 || overlapWords < 0 || overlapWords >= maxWords) {
            throw new IllegalArgumentException("Require 0 <= overlapWords < maxWords");
        }
        this.maxWords = maxWords;
        this.overlapWords = overlapWords;
    }

    @Override
    public List<Chunk> chunk(LoadedDocument doc) {
        List<Chunk> out = new ArrayList<>();
        for (String piece : split(doc.text(), maxWords, overlapWords)) {
            out.add(new Chunk(out.size(), null, piece));
        }
        return out;
    }

    /** Line-preserving sliding window. A single line longer than maxWords becomes its own window. */
    static List<String> split(String text, int maxWords, int overlapWords) {
        String[] lines = text.split("\n");
        List<String> out = new ArrayList<>();
        List<String> window = new ArrayList<>();
        int words = 0;
        for (String line : lines) {
            int lw = Chunker.wordCount(line);
            if (words + lw > maxWords && words > 0) {
                emit(out, window);
                // keep trailing lines (up to overlapWords) as the start of the next window
                List<String> carry = new ArrayList<>();
                int carried = 0;
                for (int i = window.size() - 1; i >= 0; i--) {
                    int w = Chunker.wordCount(window.get(i));
                    if (carried + w > overlapWords) break;
                    carry.addFirst(window.get(i));
                    carried += w;
                }
                window = carry;
                words = carried;
            }
            window.add(line);
            words += lw;
        }
        emit(out, window);
        return out;
    }

    private static void emit(List<String> out, List<String> window) {
        String s = String.join("\n", window).strip();
        if (!s.isEmpty() && (out.isEmpty() || !out.getLast().equals(s))) out.add(s);
    }

    @Override
    public String name() {
        return "fixed";
    }
}
