package dev.rohith.careerrag.web;

import dev.rohith.careerrag.career.CareerService;
import dev.rohith.careerrag.config.CareerRagProperties;
import dev.rohith.careerrag.eval.EvalService;
import dev.rohith.careerrag.ingest.IngestionService;
import dev.rohith.careerrag.llm.ChatModel;
import dev.rohith.careerrag.llm.EmbeddingModel;
import dev.rohith.careerrag.rag.RagService;
import dev.rohith.careerrag.retrieval.RetrievalMode;
import dev.rohith.careerrag.store.ChunkRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class ApiController {

    private final RagService rag;
    private final CareerService career;
    private final IngestionService ingestion;
    private final EvalService eval;
    private final ChunkRepository repo;
    private final ChatModel chat;
    private final EmbeddingModel embeddings;
    private final CareerRagProperties props;

    public ApiController(RagService rag, CareerService career, IngestionService ingestion, EvalService eval,
                         ChunkRepository repo, ChatModel chat, EmbeddingModel embeddings, CareerRagProperties props) {
        this.rag = rag;
        this.career = career;
        this.ingestion = ingestion;
        this.eval = eval;
        this.repo = repo;
        this.chat = chat;
        this.embeddings = embeddings;
        this.props = props;
    }

    public record AskRequest(@NotBlank @Size(max = 2000) String question, RetrievalMode mode,
                             @Min(1) @Max(20) Integer topK) {}

    public record JdRequest(@NotBlank @Size(max = 20000) String jobDescription) {}

    public record InterviewRequest(@NotBlank @Size(max = 300) String topic, @Min(1) @Max(15) Integer count) {}

    @PostMapping("/ask")
    public RagService.AskResponse ask(@Valid @RequestBody AskRequest req) {
        return rag.ask(req.question(), req.mode() == null ? RetrievalMode.HYBRID_RERANK : req.mode(),
                req.topK() == null ? props.retrieval().topK() : req.topK());
    }

    @PostMapping("/career/jd-match")
    public CareerService.JdMatchResponse jdMatch(@Valid @RequestBody JdRequest req) {
        return career.matchJobDescription(req.jobDescription());
    }

    @PostMapping("/career/interview")
    public CareerService.InterviewResponse interview(@Valid @RequestBody InterviewRequest req) {
        return career.interviewPrep(req.topic(), req.count() == null ? 6 : req.count());
    }

    @PostMapping("/ingest")
    public IngestionService.IngestReport ingest(@RequestBody(required = false) IngestionService.IngestRequest req) {
        return ingestion.ingest(req == null ? new IngestionService.IngestRequest(null, null, false) : req);
    }

    @DeleteMapping("/index")
    public Map<String, String> clearIndex() {
        repo.deleteAll();
        return Map.of("status", "index cleared");
    }

    @PostMapping("/eval")
    public EvalService.EvalReport runEval(@RequestParam(defaultValue = "5") int k,
                                          @RequestParam(defaultValue = "false") boolean generation) throws IOException {
        return eval.run(k, generation);
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("chatModel", chat.name());
        out.put("embeddingModel", embeddings.name());
        out.put("generative", chat.isGenerative());
        out.put("chunking", props.chunking());
        out.put("defaultIngestPaths", props.ingest().paths() == null ? List.of() : props.ingest().paths());
        out.put("index", repo.stats());
        return out;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> invalid(MethodArgumentNotValidException e) {
        String msg = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + " " + f.getDefaultMessage()).findFirst().orElse("invalid request");
        return ResponseEntity.badRequest().body(Map.of("error", msg));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> state(IllegalStateException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(Map.of("error", e.getMessage()));
    }
}
