package dev.rohith.careerrag.llm;

import dev.rohith.careerrag.config.CareerRagProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Locale;

@Configuration
public class ModelConfig {

    private static final Logger log = LoggerFactory.getLogger(ModelConfig.class);

    /** Each provider class implements both ChatModel and EmbeddingModel; this bean picks one. */
    @Bean
    ModelProvider modelProvider(CareerRagProperties props) {
        String provider = props.provider() == null ? "auto" : props.provider().toLowerCase(Locale.ROOT);
        boolean hasGeminiKey = props.gemini().apiKey() != null && !props.gemini().apiKey().isBlank();
        if (provider.equals("auto")) provider = hasGeminiKey ? "gemini" : "offline";

        ModelProvider models = switch (provider) {
            case "gemini" -> {
                if (!hasGeminiKey) throw new IllegalStateException(
                        "careerrag.provider=gemini but GEMINI_API_KEY is not set (get a free key at aistudio.google.com)");
                yield new GeminiModels(props.gemini(), httpClient());
            }
            case "ollama" -> new OllamaModels(props.ollama(), httpClient());
            case "offline" -> new OfflineModels();
            default -> throw new IllegalStateException("Unknown careerrag.provider: " + provider);
        };
        log.info("CareerRAG model provider: {}", models.name());
        if (models instanceof OfflineModels) {
            log.warn("Running OFFLINE: lexical hashing embeddings and no answer generation. "
                    + "Set GEMINI_API_KEY (free) or CAREERRAG_PROVIDER=ollama for the full experience.");
        }
        return models;
    }

    /** HTTP client is only created for network providers; the offline provider needs none. */
    private static RestClient.Builder httpClient() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(120));
        return RestClient.builder().requestFactory(factory);
    }
}
