package dev.rohith.careerrag.llm;

/** A provider supplies both the chat model and the embedding model (Gemini, Ollama, or offline). */
public interface ModelProvider extends ChatModel, EmbeddingModel {
}
