package dev.rohith.careerrag.career;

import com.fasterxml.jackson.databind.JsonNode;
import dev.rohith.careerrag.llm.ChatModel;
import dev.rohith.careerrag.llm.JsonOutput;
import dev.rohith.careerrag.rag.RagService;
import dev.rohith.careerrag.retrieval.HybridRetriever;
import dev.rohith.careerrag.retrieval.RetrievalMode;
import dev.rohith.careerrag.retrieval.RetrievedChunk;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Career features built on the same retrieval core. Every claim the LLM makes about the developer must
 * cite evidence passages, which keeps resume bullets honest: no evidence, no bullet.
 */
@Service
public class CareerService {

    private static final int MAX_SKILLS = 14;
    private static final int EVIDENCE_PER_SKILL = 2;

    private static final String EXTRACT_SKILLS_SYSTEM = """
            Extract the concrete technical skills, tools and competencies a job description asks for.
            Respond with JSON only: {"role":"<job title>","skills":[{"name":"<short skill name>","priority":"required|preferred"}]}.
            At most 14 skills, most important first. Use short canonical names (e.g. "Kafka", "System Design").""";

    private static final String JD_MATCH_SYSTEM = """
            You are a strict but encouraging career coach for a software engineering student.
            You get a job's required skills and numbered EVIDENCE passages taken from the candidate's own
            resume, source code and docs. Assess the candidate ONLY from the evidence.
            Respond with JSON only, in this shape:
            {
              "skills":[{"skill":"","status":"strong|partial|missing","evidence":[<passage numbers>],"note":"one sentence"}],
              "tailoredBullets":[{"bullet":"resume bullet: strong verb, what was built, how, measurable result","evidence":[<numbers>]}],
              "learningPlan":[{"skill":"","why":"why it matters for this role","steps":["3-4 concrete steps"],
                               "miniProject":"a small project that would extend the candidate's EXISTING projects to prove this skill"}],
              "summary":"2-3 sentence honest assessment"
            }
            Rules: "strong" needs direct evidence of using the skill; "partial" means related or shallow use;
            "missing" means no evidence. Every tailored bullet must be fully supported by its cited evidence:
            never invent numbers or technologies. Give 3-5 bullets, and a learning plan for the missing/partial skills
            (most important first, max 5).""";

    private static final String INTERVIEW_SYSTEM = """
            You are a senior engineer interviewing a candidate about THEIR OWN projects. Using only the numbered
            passages from the candidate's code and docs, write interview questions an interviewer would really ask
            (design decisions, trade-offs, failure modes, scaling, security, testing), plus an answer outline grounded
            in the passages. Respond with JSON only:
            {"questions":[{"question":"","difficulty":"easy|medium|hard","answerOutline":["key points"],
                           "followUp":"a harder follow-up","evidence":[<passage numbers>]}]}""";

    private final HybridRetriever retriever;
    private final ChatModel chat;

    public CareerService(HybridRetriever retriever, ChatModel chat) {
        this.retriever = retriever;
        this.chat = chat;
    }

    public record JdMatchResponse(String role, int matchScore, List<String> skillsAsked, JsonNode analysis,
                                  List<RagService.Citation> evidence, String model, boolean generated) {}

    public JdMatchResponse matchJobDescription(String jobDescription) {
        String role = "";
        List<String> skills = new ArrayList<>();
        if (chat.isGenerative()) {
            JsonNode json = JsonOutput.parse(chat.chat(EXTRACT_SKILLS_SYSTEM, jobDescription, true).text());
            role = json.path("role").asText("");
            for (JsonNode s : json.path("skills")) {
                String name = s.path("name").asText("").strip();
                if (!name.isEmpty() && !skills.contains(name)) skills.add(name);
            }
        }
        if (skills.isEmpty()) skills.addAll(SkillVocabulary.extract(jobDescription));
        if (skills.size() > MAX_SKILLS) skills = new ArrayList<>(skills.subList(0, MAX_SKILLS));

        // Retrieve evidence per skill, de-duplicated across skills.
        Map<Long, RetrievedChunk> evidence = new LinkedHashMap<>();
        Map<String, List<RetrievedChunk>> perSkill = new LinkedHashMap<>();
        for (String skill : skills) {
            List<RetrievedChunk> hits = retriever.retrieve(skill, RetrievalMode.HYBRID, EVIDENCE_PER_SKILL);
            perSkill.put(skill, hits);
            for (RetrievedChunk h : hits) evidence.putIfAbsent(h.chunkId(), h);
        }
        List<RetrievedChunk> evidenceList = new ArrayList<>(evidence.values());
        List<RagService.Citation> citations = RagService.toCitations(evidenceList);

        JsonNode analysis;
        boolean generated = false;
        if (chat.isGenerative() && !skills.isEmpty()) {
            String user = "Target role: " + role + "\nRequired skills: " + String.join(", ", skills)
                    + "\n\nJob description:\n" + jobDescription
                    + "\n\nEVIDENCE:\n" + RagService.formatContext(evidenceList);
            analysis = JsonOutput.parse(chat.chat(JD_MATCH_SYSTEM, user, true).text());
            generated = !analysis.isMissingNode();
        } else {
            analysis = com.fasterxml.jackson.databind.node.MissingNode.getInstance();
        }
        if (!generated) analysis = offlineAnalysis(perSkill, evidenceList);

        return new JdMatchResponse(role, matchScore(analysis), skills, analysis, citations, chat.name(), generated);
    }

    public record InterviewResponse(String topic, JsonNode result, List<RagService.Citation> evidence, String model) {}

    public InterviewResponse interviewPrep(String topic, int count) {
        List<RetrievedChunk> chunks = retriever.retrieve(topic, RetrievalMode.HYBRID_RERANK, 8);
        List<RagService.Citation> citations = RagService.toCitations(chunks);
        JsonNode result;
        if (chat.isGenerative() && !chunks.isEmpty()) {
            String user = "Topic / project: " + topic + "\nWrite " + count + " questions.\n\nPassages:\n"
                    + RagService.formatContext(chunks);
            result = JsonOutput.parse(chat.chat(INTERVIEW_SYSTEM, user, true).text());
        } else {
            var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            var node = mapper.createObjectNode();
            node.put("note", chunks.isEmpty() ? "No matching passages: ingest your projects first."
                    : "Offline mode: questions need an LLM. Review the evidence passages below and explain each one aloud.");
            result = node;
        }
        return new InterviewResponse(topic, result, citations, chat.name());
    }

    /** Percentage of asked skills covered, counting "partial" as half. */
    static int matchScore(JsonNode analysis) {
        int total = 0;
        double covered = 0;
        for (JsonNode s : analysis.path("skills")) {
            total++;
            switch (s.path("status").asText("missing")) {
                case "strong" -> covered += 1;
                case "partial" -> covered += 0.5;
                default -> { }
            }
        }
        return total == 0 ? 0 : (int) Math.round(100 * covered / total);
    }

    /** Without an LLM: a skill counts as partial evidence if a keyword hit appears among its results. */
    private static JsonNode offlineAnalysis(Map<String, List<RetrievedChunk>> perSkill, List<RetrievedChunk> evidenceList) {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var root = mapper.createObjectNode();
        var arr = root.putArray("skills");
        perSkill.forEach((skill, hits) -> {
            var s = arr.addObject();
            s.put("skill", skill);
            var ev = s.putArray("evidence");
            boolean keywordHit = false;
            for (RetrievedChunk h : hits) {
                if (h.ranks().containsKey("keyword")) keywordHit = true;
                for (int i = 0; i < evidenceList.size(); i++) {
                    if (evidenceList.get(i).chunkId() == h.chunkId()) ev.add(i + 1);
                }
            }
            s.put("status", keywordHit ? "partial" : "missing");
            s.put("note", keywordHit ? "Keyword evidence found; set an LLM provider for a real assessment."
                    : "No keyword evidence found in ingested files.");
        });
        root.put("summary", "Offline heuristic only. Configure GEMINI_API_KEY for tailored bullets and a learning plan.");
        return root;
    }
}
