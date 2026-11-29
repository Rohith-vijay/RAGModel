package dev.rohith.careerrag.llm;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import java.util.function.Supplier;

/** Exponential backoff for rate limits (HTTP 429) and transient server/network errors. */
final class Retry {

    private static final Logger log = LoggerFactory.getLogger(Retry.class);
    private static final int MAX_ATTEMPTS = 5;

    private Retry() {}

    static <T> T withBackoff(String operation, Supplier<T> call) {
        long delayMs = 2000;
        for (int attempt = 1; ; attempt++) {
            try {
                return call.get();
            } catch (HttpClientErrorException.TooManyRequests | HttpServerErrorException | ResourceAccessException e) {
                if (attempt >= MAX_ATTEMPTS) throw e;
                log.warn("{} failed (attempt {}/{}): {}. Retrying in {} ms", operation, attempt, MAX_ATTEMPTS,
                        e.getMessage(), delayMs);
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
                delayMs *= 2;
            }
        }
    }
}
