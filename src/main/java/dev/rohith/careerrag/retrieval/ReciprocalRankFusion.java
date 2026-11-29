package dev.rohith.careerrag.retrieval;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reciprocal Rank Fusion (Cormack et al., 2009): score(d) = sum over lists of 1 / (k + rank(d)).
 * Uses only ranks, so it can combine retrievers whose raw scores are not comparable
 * (cosine similarity vs. ts_rank). k (typically 60) damps the advantage of the very top ranks.
 */
public final class ReciprocalRankFusion {

    private ReciprocalRankFusion() {}

    public static List<RetrievedChunk> fuse(Map<String, List<RetrievedChunk>> rankedLists, int k) {
        Map<Long, RetrievedChunk> byId = new LinkedHashMap<>();
        Map<Long, Double> scores = new LinkedHashMap<>();
        Map<Long, Map<String, Integer>> ranks = new LinkedHashMap<>();

        rankedLists.forEach((retriever, list) -> {
            for (int i = 0; i < list.size(); i++) {
                RetrievedChunk c = list.get(i);
                int rank = i + 1;
                byId.putIfAbsent(c.chunkId(), c);
                scores.merge(c.chunkId(), 1.0 / (k + rank), Double::sum);
                ranks.computeIfAbsent(c.chunkId(), id -> new LinkedHashMap<>()).put(retriever, rank);
            }
        });

        List<RetrievedChunk> fused = new ArrayList<>();
        byId.forEach((id, c) -> fused.add(new RetrievedChunk(c.chunkId(), c.sourcePath(), c.docType(), c.title(),
                c.heading(), c.content(), scores.get(id), ranks.get(id))));
        fused.sort(Comparator.comparingDouble(RetrievedChunk::score).reversed());
        return fused;
    }
}
