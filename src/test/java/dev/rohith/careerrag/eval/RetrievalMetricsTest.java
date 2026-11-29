package dev.rohith.careerrag.eval;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RetrievalMetricsTest {

    private final List<String> retrieved = List.of("C:\\proj\\Other.java", "C:\\proj\\RateLimitingFilter.java", "C:\\proj\\Audit.java");

    @Test
    void reciprocalRankUsesFirstRelevantPosition() {
        assertThat(RetrievalMetrics.reciprocalRank(retrieved, List.of("ratelimitingfilter"))).isEqualTo(0.5);
        assertThat(RetrievalMetrics.reciprocalRank(retrieved, List.of("Missing"))).isZero();
    }

    @Test
    void recallCountsEachRelevantSourceOnce() {
        assertThat(RetrievalMetrics.recall(retrieved, List.of("RateLimitingFilter", "Audit", "Nope"))).isCloseTo(2.0 / 3, org.assertj.core.data.Offset.offset(1e-9));
    }

    @Test
    void pathSeparatorsAreNormalised() {
        assertThat(RetrievalMetrics.isRelevant("C:\\a\\Backend_template\\docs\\SECURITY.md", List.of("Backend_template/docs"))).isTrue();
    }

    @Test
    void keywordCoverageAndPercentile() {
        assertThat(RetrievalMetrics.keywordCoverage("Uses Bucket4j token buckets", List.of("bucket4j", "redis"))).isEqualTo(0.5);
        assertThat(RetrievalMetrics.keywordCoverage("x", List.of())).isNaN();
        assertThat(RetrievalMetrics.percentile(List.of(10L, 20L, 30L, 40L), 95)).isEqualTo(40);
    }
}
