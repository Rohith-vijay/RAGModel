package dev.rohith.careerrag.ingest;

import java.util.regex.Pattern;

/**
 * Runs before anything is embedded or sent to an external model.
 * Secrets are always redacted; e-mail addresses and phone numbers are redacted when redactPii is on.
 */
public final class TextSanitizer {

    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile(
            "(?im)^(\\s*[\\w.\\-\"']*(password|passwd|secret|api[_-]?key|access[_-]?key|token|private[_-]?key|client[_-]?secret)"
                    + "[\\w.\\-\"']*\\s*[:=]\\s*)(\\S.*)$");
    private static final Pattern PRIVATE_KEY_BLOCK = Pattern.compile(
            "-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----");
    private static final Pattern KNOWN_KEY_FORMATS = Pattern.compile(
            "\\b(AKIA[0-9A-Z]{16}|AIza[0-9A-Za-z_\\-]{35}|sk-[A-Za-z0-9_\\-]{20,}|ghp_[A-Za-z0-9]{36}|rzp_(live|test)_[A-Za-z0-9]{10,})\\b");
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}");
    private static final Pattern PHONE = Pattern.compile("(?<!\\w)(\\+?\\d{1,3}[\\s\\-]?)?\\d{5}[\\s\\-]?\\d{5}(?!\\w)");

    private TextSanitizer() {}

    public static String sanitize(String text, boolean redactPii) {
        String out = PRIVATE_KEY_BLOCK.matcher(text).replaceAll("[REDACTED PRIVATE KEY]");
        out = SECRET_ASSIGNMENT.matcher(out).replaceAll("$1[REDACTED]");
        out = KNOWN_KEY_FORMATS.matcher(out).replaceAll("[REDACTED KEY]");
        if (redactPii) {
            out = EMAIL.matcher(out).replaceAll("[EMAIL]");
            out = PHONE.matcher(out).replaceAll("[PHONE]");
        }
        return out;
    }
}
