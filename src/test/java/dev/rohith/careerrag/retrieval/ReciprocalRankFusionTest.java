package dev.rohith.careerrag.retrieval;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ReciprocalRankFusionTest {

    private static RetrievedChunk c(long id) {
        return new RetrievedChunk(id, "/p/" + id, "CODE", "f" + id, null, "text", 0, new LinkedHashMap<>());
    }

    @Test
    void documentRankedWellByBothRetrieversWins() {
        Map<String, List<RetrievedChunk>> lists = new LinkedHashMap<>();
        lists.put("dense", List.of(c(1), c(2), c(3)));
        lists.put("keyword", List.of(c(3), c(2), c(4)));

        List<RetrievedChunk> fused = ReciprocalRankFusion.fuse(lists, 60);

        // 2 is 2nd in both lists; 1 and 3 are first in one list each but 3 also appears 3rd in dense
        assertThat(fused.stream().map(RetrievedChunk::chunkId)).containsExactly(3L, 2L, 1L, 4L);
        assertThat(fused.getFirst().ranks()).containsEntry("dense", 3).containsEntry("keyword", 1);
        assertThat(fused.getFirst().score()).isCloseTo(1.0 / 63 + 1.0 / 61, org.assertj.core.data.Offset.offset(1e-12));
    }

    @Test
    void emptyListsFuseToEmpty() {
        assertThat(ReciprocalRankFusion.fuse(Map.of("dense", List.of()), 60)).isEmpty();
    }
}
