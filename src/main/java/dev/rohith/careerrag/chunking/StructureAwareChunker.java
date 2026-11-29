package dev.rohith.careerrag.chunking;

import dev.rohith.careerrag.ingest.DocType;
import dev.rohith.careerrag.ingest.LoadedDocument;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Splits along the document's own structure so each chunk is one coherent unit:
 * Markdown by heading (keeping the heading path), code by top-level declaration (method, class, function),
 * resumes/PDFs by section titles and paragraphs. Sections still larger than maxWords fall back to the
 * fixed-size window, and tiny neighbouring sections are merged so chunks are not too small to be useful.
 */
public class StructureAwareChunker implements Chunker {

    private static final Pattern MD_HEADING = Pattern.compile("^(#{1,6})\\s+(.+?)\\s*#*\\s*$");
    private static final Pattern CODE_BOUNDARY = Pattern.compile(
            "^( {0,4}|\\t?)(@[A-Za-z]\\w*|public |private |protected |static |final |abstract |class |interface |record |enum |"
                    + "def |async def |function |async function |export |const \\w+ = (async )?\\(|router\\.|app\\.)");
    private static final Pattern ANNOTATION = Pattern.compile("^\\s*@[A-Za-z]\\w*");
    private static final Pattern ANNOTATION_ONLY = Pattern.compile("@[A-Za-z][\\w.]*(\\(.*\\))?");
    private static final Set<String> RESUME_SECTIONS = Set.of("education", "experience", "work experience", "projects",
            "technical skills", "skills", "achievements", "certifications", "achievements & certifications",
            "summary", "profile", "publications", "leadership", "awards", "internships", "coursework");

    private final int maxWords;
    private final int overlapWords;
    private final int minWords;

    public StructureAwareChunker(int maxWords, int overlapWords) {
        this.maxWords = maxWords;
        this.overlapWords = overlapWords;
        this.minWords = Math.max(20, maxWords / 5);
    }

    private record Section(String heading, String body) {}

    @Override
    public List<Chunk> chunk(LoadedDocument doc) {
        List<Section> sections = switch (doc.type()) {
            case DOCS -> doc.extension().equalsIgnoreCase("md") ? markdownSections(doc.text()) : paragraphSections(doc.text());
            case CODE -> codeSections(doc.text(), doc.title());
            case PDF, OTHER -> paragraphSections(doc.text());
        };
        List<Section> merged = mergeSmall(sections, doc.type() != DocType.DOCS);
        List<Chunk> out = new ArrayList<>();
        for (Section s : merged) {
            if (Chunker.wordCount(s.body()) <= maxWords) {
                out.add(new Chunk(out.size(), s.heading(), s.body().strip()));
            } else {
                for (String piece : FixedSizeChunker.split(s.body(), maxWords, overlapWords)) {
                    out.add(new Chunk(out.size(), s.heading(), piece));
                }
            }
        }
        out.removeIf(c -> c.content().isBlank());
        // re-number after removals so indices stay contiguous
        List<Chunk> renumbered = new ArrayList<>(out.size());
        for (Chunk c : out) renumbered.add(new Chunk(renumbered.size(), c.heading(), c.content()));
        return renumbered;
    }

    /** Markdown: one section per heading, with the heading path ("Setup > Docker") as context. */
    static List<Section> markdownSections(String text) {
        List<Section> out = new ArrayList<>();
        String[] path = new String[6];
        StringBuilder body = new StringBuilder();
        String heading = null;
        boolean inFence = false;
        for (String line : text.split("\n")) {
            if (line.strip().startsWith("```")) inFence = !inFence;
            Matcher m = inFence ? null : MD_HEADING.matcher(line);
            if (m != null && m.matches()) {
                addSection(out, heading, body);
                int level = m.group(1).length();
                path[level - 1] = m.group(2).strip();
                for (int i = level; i < path.length; i++) path[i] = null;
                List<String> parts = new ArrayList<>();
                for (String p : path) if (p != null) parts.add(p);
                heading = String.join(" > ", parts);
                body = new StringBuilder();
            }
            body.append(line).append('\n');
        }
        addSection(out, heading, body);
        return out;
    }

    /** Code: split before top-level declarations, keeping annotations attached to what follows them. */
    static List<Section> codeSections(String text, String fileName) {
        List<Section> out = new ArrayList<>();
        String[] lines = text.split("\n");
        StringBuilder body = new StringBuilder();
        String signature = null;
        boolean prevWasAnnotation = false;
        for (String line : lines) {
            boolean boundary = CODE_BOUNDARY.matcher(line).find() && !line.strip().startsWith("}");
            if (boundary && !prevWasAnnotation && Chunker.wordCount(body.toString()) > 0) {
                addSection(out, heading(fileName, signature), body);
                body = new StringBuilder();
                signature = null;
            }
            if (signature == null && boundary && !ANNOTATION.matcher(line).find()) {
                signature = line.strip();
            }
            // an annotation-only line (e.g. "@Transactional" or "@GetMapping("/x")") belongs to the next declaration
            if (!line.isBlank()) prevWasAnnotation = ANNOTATION_ONLY.matcher(line.strip()).matches();
            body.append(line).append('\n');
        }
        addSection(out, heading(fileName, signature), body);
        return out;
    }

    private static String heading(String fileName, String signature) {
        if (signature == null) return fileName;
        String sig = signature.replaceAll("\\s*\\{\\s*$", "");
        if (sig.length() > 100) sig = sig.substring(0, 100) + "...";
        return fileName + " > " + sig;
    }

    /** Plain text and PDFs: paragraphs, with resume-style section titles starting a new section. */
    static List<Section> paragraphSections(String text) {
        List<Section> out = new ArrayList<>();
        StringBuilder body = new StringBuilder();
        String heading = null;
        for (String line : text.split("\n")) {
            String key = line.strip().toLowerCase(Locale.ROOT).replaceAll("[:\\s]+$", "");
            if (RESUME_SECTIONS.contains(key)) {
                addSection(out, heading, body);
                heading = line.strip();
                body = new StringBuilder();
                continue;
            }
            if (line.isBlank()) {
                addSection(out, heading, body);
                body = new StringBuilder();
                continue;
            }
            body.append(line).append('\n');
        }
        addSection(out, heading, body);
        return out;
    }

    private static void addSection(List<Section> out, String heading, StringBuilder body) {
        if (!body.toString().isBlank()) out.add(new Section(heading, body.toString()));
    }

    /** Merge consecutive small sections (fields, imports, short paragraphs) into their neighbour. */
    private List<Section> mergeSmall(List<Section> sections, boolean mergeAcrossHeadings) {
        List<Section> out = new ArrayList<>();
        for (Section s : sections) {
            if (!out.isEmpty()) {
                Section last = out.getLast();
                boolean sameHeading = java.util.Objects.equals(last.heading(), s.heading());
                int combined = Chunker.wordCount(last.body()) + Chunker.wordCount(s.body());
                boolean lastSmall = Chunker.wordCount(last.body()) < minWords;
                if ((sameHeading || (mergeAcrossHeadings && lastSmall)) && combined <= maxWords) {
                    String heading = last.heading() != null ? last.heading() : s.heading();
                    out.set(out.size() - 1, new Section(heading, last.body() + "\n" + s.body()));
                    continue;
                }
            }
            out.add(s);
        }
        return out;
    }

    @Override
    public String name() {
        return "structure";
    }
}
