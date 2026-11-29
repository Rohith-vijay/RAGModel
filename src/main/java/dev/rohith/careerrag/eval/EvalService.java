package dev.rohith.careerrag.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.rohith.careerrag.config.CareerRagProperties;
import dev.rohith.careerrag.llm.ChatModel;
import dev.rohith.careerrag.llm.EmbeddingModel;
import dev.rohith.careerrag.llm.JsonOutput;
import dev.rohith.careerrag.rag.RagService;
import dev.rohith.careerrag.retrieval.HybridRetriever;
import dev.rohith.careerrag.retrieval.RetrievalMode;
import dev.rohith.careerrag.retrieval.RetrievedChunk;
import dev.rohith.careerrag.store.ChunkRepository;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class EvalService {

    private static final String JUDGE_SYSTEM = """
            You check whether an answer is faithful to its context. Split the answer into individual factual claims.
            For each claim decide if the context passages support it. Ignore claims explicitly marked as general knowledge.
            Respond with JSON only: {"claims":<total claims>,"supported":<supported claims>,"unsupported":["claim text"]}""";

    private final HybridRetriever retriever;
    private final RagService rag;
    private final ChatModel chat;
    private final EmbeddingModel embeddings;
    private final ChunkRepository repo;
    private final CareerRagProperties props;
    private final ObjectMapper mapper = new ObjectMapper();

    public EvalService(HybridRetriever retriever, RagService rag, ChatModel chat, EmbeddingModel embeddings,
                       ChunkRepository repo, CareerRagProperties props) {
        this.retriever = retriever;
        this.rag = rag;
        this.chat = chat;
        this.embeddings = embeddings;
        this.repo = repo;
        this.props = props;
    }

    public record GoldenItem(String id, String question, List<String> relevant, List<String> mustMention) {}

    public record ModeResult(RetrievalMode mode, int k, double hitRate, double recall, double mrr,
                             double avgLatencyMs, double p95LatencyMs, List<String> missedQuestionIds) {}

    public record GenerationResult(RetrievalMode mode, double keywordCoverage, double faithfulness,
                                   double citationRate, int questions, List<Map<String, Object>> unsupportedClaims) {}

    public record EvalReport(String timestamp, String embeddingModel, String chatModel, Map<String, Object> index,
                             int questions, List<ModeResult> retrieval, GenerationResult generation, String reportFile) {}

    public EvalReport run(int k, boolean includeGeneration) throws IOException {
        List<GoldenItem> items = loadGoldenSet();
        Set<RetrievalMode> modes = EnumSet.allOf(RetrievalMode.class);
        if (!chat.isGenerative()) modes.remove(RetrievalMode.HYBRID_RERANK);

        List<ModeResult> results = new ArrayList<>();
        for (RetrievalMode mode : modes) results.add(evaluateMode(items, mode, k));

        GenerationResult generation = null;
        if (includeGeneration && chat.isGenerative()) {
            RetrievalMode best = results.stream()
                    .max((a, b) -> Double.compare(a.mrr(), b.mrr())).map(ModeResult::mode).orElse(RetrievalMode.HYBRID);
            generation = evaluateGeneration(items, best, k);
        }

        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"));
        EvalReport report = new EvalReport(timestamp, embeddings.name(), chat.name(), repo.stats(), items.size(),
                results, generation, null);
        Path file = writeMarkdown(report);
        return new EvalReport(timestamp, report.embeddingModel(), report.chatModel(), report.index(), items.size(),
                results, generation, file.toString());
    }

    private ModeResult evaluateMode(List<GoldenItem> items, RetrievalMode mode, int k) {
        double hits = 0, recall = 0, mrr = 0;
        List<Long> latencies = new ArrayList<>();
        List<String> missed = new ArrayList<>();
        for (GoldenItem item : items) {
            long t0 = System.nanoTime();
            List<String> paths = retriever.retrieve(item.question(), mode, k).stream().map(RetrievedChunk::sourcePath).toList();
            latencies.add((System.nanoTime() - t0) / 1_000_000);
            boolean hit = RetrievalMetrics.hit(paths, item.relevant());
            if (hit) hits++;
            else missed.add(item.id());
            recall += RetrievalMetrics.recall(paths, item.relevant());
            mrr += RetrievalMetrics.reciprocalRank(paths, item.relevant());
        }
        int n = Math.max(1, items.size());
        double avg = latencies.stream().mapToLong(Long::longValue).average().orElse(0);
        return new ModeResult(mode, k, hits / n, recall / n, mrr / n, avg, RetrievalMetrics.percentile(latencies, 95), missed);
    }

    private GenerationResult evaluateGeneration(List<GoldenItem> items, RetrievalMode mode, int k) {
        double coverageSum = 0, faithSum = 0, citedCount = 0;
        int coverageN = 0, faithN = 0;
        List<Map<String, Object>> unsupported = new ArrayList<>();
        for (GoldenItem item : items) {
            RagService.AskResponse res = rag.ask(item.question(), mode, k);
            double cov = RetrievalMetrics.keywordCoverage(res.answer(), item.mustMention());
            if (!Double.isNaN(cov)) {
                coverageSum += cov;
                coverageN++;
            }
            if (res.answer().matches("(?s).*\\[\\d+].*")) citedCount++;

            List<RetrievedChunk> context = retriever.retrieve(item.question(), mode, k);
            String user = "Context:\n" + RagService.formatContext(context) + "\nAnswer to check:\n" + res.answer();
            JsonNode judged = JsonOutput.parse(chat.chat(JUDGE_SYSTEM, user, true).text());
            int claims = judged.path("claims").asInt(0);
            if (claims > 0) {
                faithSum += Math.min(1.0, judged.path("supported").asDouble(0) / claims);
                faithN++;
                if (judged.path("unsupported").size() > 0) {
                    unsupported.add(Map.of("id", item.id(), "claims", judged.path("unsupported").toString()));
                }
            }
        }
        return new GenerationResult(mode, coverageN == 0 ? Double.NaN : coverageSum / coverageN,
                faithN == 0 ? Double.NaN : faithSum / faithN, citedCount / Math.max(1, items.size()),
                items.size(), unsupported);
    }

    public List<GoldenItem> loadGoldenSet() throws IOException {
        Path p = Path.of(props.eval().goldenSet());
        if (!Files.exists(p)) throw new IllegalStateException("Golden set not found at " + p.toAbsolutePath());
        JsonNode root = mapper.readTree(p.toFile());
        List<GoldenItem> items = new ArrayList<>();
        for (JsonNode n : root.path("items")) {
            items.add(new GoldenItem(n.path("id").asText(), n.path("question").asText(),
                    mapper.convertValue(n.path("relevant"), mapper.getTypeFactory().constructCollectionType(List.class, String.class)),
                    n.has("mustMention") ? mapper.convertValue(n.path("mustMention"),
                            mapper.getTypeFactory().constructCollectionType(List.class, String.class)) : List.of()));
        }
        return items;
    }

    private Path writeMarkdown(EvalReport r) throws IOException {
        StringBuilder md = new StringBuilder("# CareerRAG evaluation report\n\n")
                .append("- Run: ").append(r.timestamp()).append('\n')
                .append("- Embeddings: `").append(r.embeddingModel()).append("`\n")
                .append("- Chat model: `").append(r.chatModel()).append("`\n")
                .append("- Index: ").append(r.index()).append('\n')
                .append("- Questions: ").append(r.questions()).append("\n\n")
                .append("## Retrieval\n\n| Mode | Hit@k | Recall@k | MRR | Avg latency (ms) | p95 latency (ms) | Missed |\n")
                .append("|---|---|---|---|---|---|---|\n");
        for (ModeResult m : r.retrieval()) {
            md.append(String.format(Locale.ROOT, "| %s (k=%d) | %.2f | %.2f | %.3f | %.0f | %.0f | %s |%n",
                    m.mode(), m.k(), m.hitRate(), m.recall(), m.mrr(), m.avgLatencyMs(), m.p95LatencyMs(),
                    String.join(", ", m.missedQuestionIds())));
        }
        if (r.generation() != null) {
            GenerationResult g = r.generation();
            md.append("\n## Generation (").append(g.mode()).append(")\n\n")
                    .append(String.format(Locale.ROOT, "- Faithfulness (LLM judge): %.2f%n", g.faithfulness()))
                    .append(String.format(Locale.ROOT, "- Key-term coverage: %.2f%n", g.keywordCoverage()))
                    .append(String.format(Locale.ROOT, "- Answers with citations: %.2f%n", g.citationRate()));
            for (Map<String, Object> u : g.unsupportedClaims()) {
                md.append("- Unsupported in ").append(u.get("id")).append(": ").append(u.get("claims")).append('\n');
            }
        }
        Path dir = Path.of(props.eval().reportDir());
        Files.createDirectories(dir);
        Path file = dir.resolve("report-" + r.timestamp() + ".md");
        Files.writeString(file, md.toString());
        return file.toAbsolutePath();
    }
}
