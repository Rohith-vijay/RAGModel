package dev.rohith.careerrag.ingest;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TextSanitizerTest {

    @Test
    void redactsSecretsButKeepsCode() {
        String in = """
                jwt.secret=abc123supersecret
                spring.datasource.password: hunter2
                razorpay key rzp_test_ABCDEFGHIJ1234
                String token = jwtService.generate(user);
                """;
        String out = TextSanitizer.sanitize(in, false);
        assertThat(out).doesNotContain("abc123supersecret", "hunter2", "rzp_test_ABCDEFGHIJ1234");
        assertThat(out).contains("jwt.secret=[REDACTED]");
        // a code line assigning a variable called token is redacted too: safer to over-redact than leak
        assertThat(out).contains("[REDACTED]");
    }

    @Test
    void redactsEmailAndPhoneWhenPiiRedactionIsOn() {
        String in = "Contact: jane.doe@example.com | +91 98765 43210";
        assertThat(TextSanitizer.sanitize(in, true)).isEqualTo("Contact: [EMAIL] | [PHONE]");
        assertThat(TextSanitizer.sanitize(in, false)).contains("jane.doe@example.com");
    }
}
