package dev.rohith.careerrag.career;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Deterministic skill extraction, used when no LLM is configured or the LLM returns unusable output. */
final class SkillVocabulary {

    private static final List<String> SKILLS = List.of(
            "Java", "Spring Boot", "Spring Security", "Spring Cloud", "Spring AI", "Hibernate", "JPA", "Microservices",
            "REST", "GraphQL", "gRPC", "Kafka", "RabbitMQ", "Redis", "PostgreSQL", "MySQL", "MongoDB", "Elasticsearch",
            "Docker", "Kubernetes", "AWS", "GCP", "Azure", "Terraform", "CI/CD", "GitHub Actions", "Jenkins", "Linux",
            "Python", "Go", "Kotlin", "TypeScript", "JavaScript", "React", "Node.js", "Next.js", "SQL", "NoSQL",
            "JUnit", "Testcontainers", "Mockito", "System Design", "Distributed Systems", "OAuth2", "JWT",
            "WebSocket", "Observability", "Prometheus", "Grafana", "OpenTelemetry", "Machine Learning", "Deep Learning",
            "LLM", "RAG", "Generative AI", "Prompt Engineering", "Vector Database", "Embeddings", "LangChain",
            "PyTorch", "TensorFlow", "NLP", "Fine-tuning", "MLOps", "Data Structures", "Algorithms", "Agile");

    private SkillVocabulary() {}

    static List<String> extract(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        List<String> found = new ArrayList<>();
        for (String skill : SKILLS) {
            String pattern = "(?<![a-z0-9])" + Pattern.quote(skill.toLowerCase(Locale.ROOT)) + "(?![a-z0-9])";
            if (Pattern.compile(pattern).matcher(lower).find()) found.add(skill);
        }
        return found;
    }
}
