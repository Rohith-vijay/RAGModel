package dev.rohith.careerrag.rag;

import dev.rohith.careerrag.llm.ChatModel;
import dev.rohith.careerrag.retrieval.HybridRetriever;
import dev.rohith.careerrag.retrieval.RetrievalMode;
import dev.rohith.careerrag.retrieval.RetrievedChunk;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class RagService {

    static final String ANSWER_SYSTEM = """
            You are CareerRAG, an assistant that answers questions about one developer's own resume, projects,
            source code and notes. Rules:
            1. Use ONLY the numbered context passages. Do not use outside knowledge about the developer.
            2. Cite every factual sentence with the passage number(s) in square brackets, e.g. [2] or [1][3].
            3. If the context does not contain the answer, say exactly what is missing instead of guessing.
            4. You may explain general technical concepts briefly when it helps, but mark them as general knowledge.
            5. Be concise and concrete: name classes, files, technologies and numbers from the context.""";

    private final HybridRetriever retriever;
    private final ChatModel chat;

    public RagService(HybridRetriever retriever, ChatModel chat) {
        this.retriever = retriever;
        this.chat = chat;
    }

    public record Citation(int n, String sourcePath, String title, String heading, String docType,
                           String snippet, double score, Map<String, Integer> ranks) {}

    public record AskResponse(String question, String answer, List<Citation> citations, RetrievalMode mode,
                              Map<String, Long> timingsMs, int inputTokens, int outputTokens, String model) {}

    public AskResponse ask(String question, RetrievalMode mode, int topK) {
        Map<String, Long> timings = new LinkedHashMap<>();
        long t0 = System.nanoTime();
        List<RetrievedChunk> chunks = retriever.retrieve(question, mode, topK);
        timings.put("retrieval", (System.nanoTime() - t0) / 1_000_000);

        List<Citation> citations = toCitations(chunks);
        if (chunks.isEmpty()) {
            return new AskResponse(question, "Nothing has been ingested that matches this question yet. "
                    + "Ingest your resume and project folders first.", citations, mode, timings, 0, 0, chat.name());
        }

        long t1 = System.nanoTime();
        String answer;
        int in = 0, out = 0;
        if (chat.isGenerative()) {
            String user = "Context:\n" + formatContext(chunks) + "\n\nQuestion: " + question;
            ChatModel.ChatResult res = chat.chat(ANSWER_SYSTEM, user, false);
            answer = res.text();
            in = res.inputTokens();
            out = res.outputTokens();
        } else {
            answer = offlineAnswer(chunks);
        }
        timings.put("generation", (System.nanoTime() - t1) / 1_000_000);
        timings.put("total", (System.nanoTime() - t0) / 1_000_000);
        return new AskResponse(question, answer, citations, mode, timings, in, out, chat.name());
    }

    public static String formatContext(List<RetrievedChunk> chunks) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < chunks.size(); i++) {
            RetrievedChunk c = chunks.get(i);
            sb.append("[").append(i + 1).append("] (source: ").append(c.title());
            if (c.heading() != null && !c.heading().isBlank()) sb.append(" > ").append(c.heading());
            sb.append(")\n").append(c.content().strip()).append("\n\n");
        }
        return sb.toString();
    }

    public static List<Citation> toCitations(List<RetrievedChunk> chunks) {
        List<Citation> out = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            RetrievedChunk c = chunks.get(i);
            String snippet = c.content().length() > 400 ? c.content().substring(0, 400) + "..." : c.content();
            out.add(new Citation(i + 1, c.sourcePath(), c.title(), c.heading(), c.docType(), snippet, c.score(), c.ranks()));
        }
        return out;
    }

    private static String offlineAnswer(List<RetrievedChunk> chunks) {
        StringBuilder sb = new StringBuilder("Offline mode (no LLM configured): these are the most relevant passages. "
                + "Set GEMINI_API_KEY to get a generated, cited answer.\n");
        for (int i = 0; i < chunks.size(); i++) {
            sb.append("\n[").append(i + 1).append("] ").append(chunks.get(i).label());
        }
        return sb.toString();
    }
}
