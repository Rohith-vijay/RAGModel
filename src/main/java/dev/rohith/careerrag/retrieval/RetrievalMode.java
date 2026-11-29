package dev.rohith.careerrag.retrieval;

public enum RetrievalMode {
    /** Embedding similarity only: good at paraphrases and concepts, weak at exact names and IDs. */
    DENSE,
    /** Full-text search only: good at exact terms (class names, libraries), blind to synonyms. */
    KEYWORD,
    /** Both, fused with Reciprocal Rank Fusion. */
    HYBRID,
    /** Hybrid candidates re-scored by the LLM acting as a cross-encoder-style reranker. */
    HYBRID_RERANK
}
