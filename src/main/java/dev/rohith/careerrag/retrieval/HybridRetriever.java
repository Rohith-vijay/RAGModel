package dev.rohith.careerrag.retrieval;

import com.fasterxml.jackson.databind.JsonNode;
import dev.rohith.careerrag.config.CareerRagProperties;
import dev.rohith.careerrag.llm.ChatModel;
import dev.rohith.careerrag.llm.EmbeddingModel;
import dev.rohith.careerrag.llm.JsonOutput;
import dev.rohith.careerrag.store.ChunkRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class HybridRetriever {

    private static final Logger log = LoggerFactory.getLogger(HybridRetriever.class);

    private static final String RERANK_SYSTEM = """
            You are a search relevance judge. Score how useful each passage is for answering the query,
            from 0 (irrelevant) to 10 (directly answers it). Judge only the passage text.
            Respond with JSON only: {"scores":[{"id":<passage id>,"score":<0-10>}]} including every passage.""";

    private final ChunkRepository repo;
    private final EmbeddingModel embeddings;
    private final ChatModel chat;
    private final CareerRagProperties.Retrieval cfg;

    public HybridRetriever(ChunkRepository repo, EmbeddingModel embeddings, ChatModel chat, CareerRagProperties props) {
        this.repo = repo;
        this.embeddings = embeddings;
        this.chat = chat;
        this.cfg = props.retrieval();
    }

    public List<RetrievedChunk> retrieve(String query, RetrievalMode mode, int topK) {
        int pool = Math.max(cfg.candidatePool(), topK);
        List<RetrievedChunk> results = switch (mode) {
            case DENSE -> withRanks(repo.denseSearch(embeddings.embedQuery(query), pool), "dense");
            case KEYWORD -> withRanks(repo.keywordSearch(query, pool), "keyword");
            case HYBRID -> hybrid(query, pool);
            case HYBRID_RERANK -> rerank(query, hybrid(query, pool));
        };
        return results.size() > topK ? results.subList(0, topK) : results;
    }

    private List<RetrievedChunk> hybrid(String query, int pool) {
        Map<String, List<RetrievedChunk>> lists = new LinkedHashMap<>();
        lists.put("dense", repo.denseSearch(embeddings.embedQuery(query), pool));
        lists.put("keyword", repo.keywordSearch(query, pool));
        return ReciprocalRankFusion.fuse(lists, cfg.rrfK());
    }

    /**
     * The first stage optimises recall cheaply; reranking spends one LLM call to optimise precision of the
     * top results. If the model is unavailable or returns bad JSON, the fused order is kept.
     */
    private List<RetrievedChunk> rerank(String query, List<RetrievedChunk> candidates) {
        if (!chat.isGenerative() || candidates.isEmpty()) return candidates;
        StringBuilder prompt = new StringBuilder("Query: ").append(query).append("\n\nPassages:\n");
        for (int i = 0; i < candidates.size(); i++) {
            RetrievedChunk c = candidates.get(i);
            String text = c.content().length() > 700 ? c.content().substring(0, 700) + "..." : c.content();
            prompt.append("\n[id=").append(i).append("] (").append(c.label()).append(")\n").append(text).append('\n');
        }
        try {
            JsonNode json = JsonOutput.parse(chat.chat(RERANK_SYSTEM, prompt.toString(), true).text());
            Map<Integer, Double> scores = new HashMap<>();
            for (JsonNode s : json.path("scores")) scores.put(s.path("id").asInt(-1), s.path("score").asDouble(0));
            if (scores.isEmpty()) return candidates;
            List<RetrievedChunk> out = new ArrayList<>();
            for (int i = 0; i < candidates.size(); i++) {
                RetrievedChunk c = candidates.get(i);
                Map<String, Integer> ranks = new LinkedHashMap<>(c.ranks());
                ranks.put("fused", i + 1);
                // tie-break on the fused score so equal LLM scores keep the first-stage order
                double score = scores.getOrDefault(i, 0.0) + c.score();
                out.add(new RetrievedChunk(c.chunkId(), c.sourcePath(), c.docType(), c.title(), c.heading(),
                        c.content(), score, ranks));
            }
            out.sort(Comparator.comparingDouble(RetrievedChunk::score).reversed());
            return out;
        } catch (RuntimeException e) {
            log.warn("Rerank failed, keeping fused order: {}", e.getMessage());
            return candidates;
        }
    }

    private static List<RetrievedChunk> withRanks(List<RetrievedChunk> list, String retriever) {
        List<RetrievedChunk> out = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            RetrievedChunk c = list.get(i);
            Map<String, Integer> ranks = new LinkedHashMap<>();
            ranks.put(retriever, i + 1);
            out.add(new RetrievedChunk(c.chunkId(), c.sourcePath(), c.docType(), c.title(), c.heading(),
                    c.content(), c.score(), ranks));
        }
        return out;
    }
}
