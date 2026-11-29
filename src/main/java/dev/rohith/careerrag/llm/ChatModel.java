package dev.rohith.careerrag.llm;

/** Minimal chat abstraction so the RAG core does not depend on any one vendor SDK. */
public interface ChatModel {

    ChatResult chat(String systemPrompt, String userPrompt, boolean jsonOutput);

    /** False for the offline model: callers then use deterministic fallbacks instead of LLM output. */
    default boolean isGenerative() {
        return true;
    }

    String name();

    record ChatResult(String text, int inputTokens, int outputTokens) {}
}
