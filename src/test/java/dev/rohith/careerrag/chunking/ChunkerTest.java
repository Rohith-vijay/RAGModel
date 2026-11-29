package dev.rohith.careerrag.chunking;

import dev.rohith.careerrag.ingest.DocType;
import dev.rohith.careerrag.ingest.LoadedDocument;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChunkerTest {

    private static final String JAVA = """
            package demo;

            import java.util.List;

            @Service
            public class PaymentService {

                private final Repo repo;

                @Transactional
                public void charge(String idempotencyKey) {
                    if (repo.exists(idempotencyKey)) return;
                    repo.save(idempotencyKey);
                }

                public void refund(String id) {
                    repo.delete(id);
                }
            }
            """;

    @Test
    void codeIsSplitAtMethodsAndAnnotationsStayWithTheirMethod() {
        var doc = new LoadedDocument("/x/PaymentService.java", DocType.CODE, "PaymentService.java", "java", JAVA);
        // maxWords small enough that methods cannot be merged together
        List<Chunk> chunks = new StructureAwareChunker(15, 0).chunk(doc);

        Chunk charge = chunks.stream().filter(c -> c.content().contains("charge(")).findFirst().orElseThrow();
        assertThat(charge.content()).contains("@Transactional");
        assertThat(charge.heading()).startsWith("PaymentService.java > ").contains("charge");
        assertThat(chunks.stream().filter(c -> c.content().contains("refund(")).findFirst().orElseThrow().content())
                .doesNotContain("charge(");
    }

    @Test
    void markdownChunksCarryTheirHeadingPath() {
        String md = "# Setup\nintro text here\n## Docker\nrun docker compose up to start postgres\n## Keys\nset the api key\n";
        var doc = new LoadedDocument("/x/README.md", DocType.DOCS, "README.md", "md", md);
        List<Chunk> chunks = new StructureAwareChunker(8, 0).chunk(doc);

        assertThat(chunks).anySatisfy(c -> {
            assertThat(c.heading()).isEqualTo("Setup > Docker");
            assertThat(c.content()).contains("docker compose");
        });
    }

    @Test
    void resumeSectionsBecomeHeadings() {
        String resume = "Jane Doe\nEducation\nKL University, CGPA 9.5\nProjects\nBuilt a payments platform with Spring Boot\n";
        var doc = new LoadedDocument("/x/Resume.pdf", DocType.PDF, "Resume.pdf", "pdf", resume);
        List<Chunk> chunks = new StructureAwareChunker(6, 0).chunk(doc);

        assertThat(chunks).anySatisfy(c -> {
            assertThat(c.heading()).isEqualTo("Projects");
            assertThat(c.content()).contains("payments platform");
        });
    }

    @Test
    void fixedWindowsOverlapAndCoverAllText() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 100; i++) sb.append("line").append(i).append(" a b c\n");
        List<String> pieces = FixedSizeChunker.split(sb.toString(), 40, 8);

        assertThat(pieces).hasSizeGreaterThan(5);
        assertThat(pieces.getFirst()).startsWith("line0 ");
        assertThat(pieces.getLast()).contains("line99");
        // consecutive windows share their boundary line(s)
        String lastLineOfFirst = pieces.get(0).lines().reduce((a, b) -> b).orElseThrow();
        assertThat(pieces.get(1)).contains(lastLineOfFirst);
        pieces.forEach(p -> assertThat(Chunker.wordCount(p)).isLessThanOrEqualTo(40));
    }
}
