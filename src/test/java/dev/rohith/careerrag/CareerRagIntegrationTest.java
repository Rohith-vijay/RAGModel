package dev.rohith.careerrag;

import dev.rohith.careerrag.career.CareerService;
import dev.rohith.careerrag.eval.EvalService;
import dev.rohith.careerrag.ingest.IngestionService;
import dev.rohith.careerrag.rag.RagService;
import dev.rohith.careerrag.retrieval.HybridRetriever;
import dev.rohith.careerrag.retrieval.RetrievalMode;
import dev.rohith.careerrag.retrieval.RetrievedChunk;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** End-to-end against a real pgvector database, using the deterministic offline models (no network). */
@SpringBootTest(properties = {"careerrag.provider=offline", "careerrag.ingest.paths=", "server.address=127.0.0.1"})
@Testcontainers
class CareerRagIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

    @TempDir
    static Path corpus;

    @DynamicPropertySource
    static void evalPaths(DynamicPropertyRegistry registry) {
        registry.add("careerrag.eval.golden-set", () -> corpus.resolve("golden.json").toString());
        registry.add("careerrag.eval.report-dir", () -> corpus.resolve("reports").toString());
    }

    @BeforeAll
    static void writeCorpus() throws IOException {
        Files.writeString(corpus.resolve("RateLimitingFilter.java"), """
                @Component
                public class RateLimitingFilter extends OncePerRequestFilter {
                    // Bucket4j token bucket: 10 login attempts per minute per IP address
                    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

                    @Override
                    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) {
                        Bucket bucket = buckets.computeIfAbsent(clientIp(req), ip -> newBucket());
                        if (!bucket.tryConsume(1)) { res.setStatus(429); return; }
                        chain.doFilter(req, res);
                    }
                }
                """);
        Files.writeString(corpus.resolve("OutboxPublisher.java"), """
                @Service
                public class OutboxPublisher {
                    // Transactional outbox: order events are saved in the same DB transaction and relayed to RabbitMQ later
                    @Scheduled(fixedDelay = 5000)
                    public void relayPendingEvents() {
                        outboxRepository.findPending().forEach(e -> rabbitTemplate.convertAndSend("orders", e.payload()));
                    }
                }
                """);
        Files.writeString(corpus.resolve("README.md"), """
                # Trust Platform
                Donation platform for a charitable trust.
                ## Security
                Refresh token rotation with reuse detection; JWT in HttpOnly cookies. Contact admin@example.org
                ## Deployment
                Deployed with Docker on Railway behind Cloudflare.
                """);
        Files.createDirectories(corpus.resolve("node_modules"));
        Files.writeString(corpus.resolve("node_modules/ignored.js"), "should never be ingested");
        Files.writeString(corpus.resolve("golden.json"), """
                {"items":[
                  {"id":"rl","question":"How is rate limiting done with Bucket4j?","relevant":["RateLimitingFilter"]},
                  {"id":"ob","question":"transactional outbox RabbitMQ relay","relevant":["OutboxPublisher"]},
                  {"id":"dep","question":"Where is the platform deployed?","relevant":["README.md"]}
                ]}""");
    }

    @Autowired IngestionService ingestion;
    @Autowired HybridRetriever retriever;
    @Autowired RagService rag;
    @Autowired CareerService career;
    @Autowired EvalService eval;

    @Test
    void endToEnd() throws IOException {
        var first = ingestion.ingest(new IngestionService.IngestRequest(List.of(corpus.toString()), null, false));
        assertThat(first.failures()).isEmpty();
        assertThat(first.filesIngested()).isEqualTo(3); // .java x2 + .md; json and node_modules skipped
        assertThat(first.chunksWritten()).isGreaterThanOrEqualTo(3);

        // unchanged files are skipped on re-ingest (content hashing)
        var second = ingestion.ingest(new IngestionService.IngestRequest(List.of(corpus.toString()), null, false));
        assertThat(second.filesIngested()).isZero();
        assertThat(second.filesUnchanged()).isEqualTo(3);

        for (RetrievalMode mode : List.of(RetrievalMode.DENSE, RetrievalMode.KEYWORD, RetrievalMode.HYBRID)) {
            List<RetrievedChunk> hits = retriever.retrieve("Bucket4j rate limiting", mode, 3);
            assertThat(hits).as(mode.name()).isNotEmpty();
            assertThat(hits.getFirst().title()).as(mode.name()).isEqualTo("RateLimitingFilter.java");
        }
        // camelCase identifiers are split for keyword search: "outbox publisher" finds OutboxPublisher
        assertThat(retriever.retrieve("outbox publisher", RetrievalMode.KEYWORD, 3).getFirst().title())
                .isEqualTo("OutboxPublisher.java");

        var hybrid = retriever.retrieve("rate limiting", RetrievalMode.HYBRID, 3).getFirst();
        assertThat(hybrid.ranks()).containsKeys("dense", "keyword");

        // PII was redacted before storage
        var readme = retriever.retrieve("security refresh token rotation", RetrievalMode.KEYWORD, 1).getFirst();
        assertThat(readme.content()).contains("[EMAIL]").doesNotContain("admin@example.org");
        assertThat(readme.heading()).isEqualTo("Trust Platform > Security");

        var answer = rag.ask("How does rate limiting work?", RetrievalMode.HYBRID_RERANK, 3);
        assertThat(answer.citations()).isNotEmpty();
        assertThat(answer.answer()).contains("Offline mode");

        var jd = career.matchJobDescription("Backend intern: Java, Spring Boot, RabbitMQ, Kubernetes, Docker");
        assertThat(jd.skillsAsked()).contains("RabbitMQ", "Kubernetes");
        assertThat(jd.analysis().path("skills").size()).isEqualTo(jd.skillsAsked().size());

        var report = eval.run(3, false);
        assertThat(report.retrieval()).hasSize(3); // rerank mode is skipped without an LLM
        report.retrieval().forEach(m -> assertThat(m.hitRate()).as(m.mode().name()).isGreaterThan(0));
        assertThat(Path.of(report.reportFile())).exists();
    }
}
