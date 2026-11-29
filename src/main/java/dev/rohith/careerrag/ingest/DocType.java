package dev.rohith.careerrag.ingest;

import java.util.Locale;
import java.util.Set;

public enum DocType {
    PDF, DOCS, CODE, OTHER;

    private static final Set<String> CODE_EXT = Set.of("java", "ts", "tsx", "js", "jsx", "py", "sql", "kt", "go", "cs");
    private static final Set<String> DOC_EXT = Set.of("md", "txt", "rst");

    public static DocType fromExtension(String ext) {
        String e = ext.toLowerCase(Locale.ROOT);
        if (e.equals("pdf")) return PDF;
        if (DOC_EXT.contains(e)) return DOCS;
        if (CODE_EXT.contains(e)) return CODE;
        return OTHER;
    }
}
