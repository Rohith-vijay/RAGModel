package dev.rohith.careerrag.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;

/** Parses model output that should be JSON, tolerating ```json fences and leading/trailing prose. */
public final class JsonOutput {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JsonOutput() {}

    public static JsonNode parse(String text) {
        if (text == null) return MissingNode.getInstance();
        String t = text.strip();
        int start = t.indexOf('{');
        int end = t.lastIndexOf('}');
        if (start < 0 || end <= start) return MissingNode.getInstance();
        try {
            return MAPPER.readTree(t.substring(start, end + 1));
        } catch (Exception e) {
            return MissingNode.getInstance();
        }
    }
}
