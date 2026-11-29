package dev.rohith.careerrag.ingest;

import dev.rohith.careerrag.chunking.Chunk;
import dev.rohith.careerrag.chunking.Chunker;
import dev.rohith.careerrag.config.CareerRagProperties;
import dev.rohith.careerrag.llm.EmbeddingModel;
import dev.rohith.careerrag.store.ChunkRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class IngestionService {

    private static final Logger log = LoggerFactory.getLogger(IngestionService.class);
    private static final Pattern CAMEL = Pattern.compile("\\b[a-z]+[A-Z][A-Za-z0-9]*\\b|\\b[A-Z][a-z0-9]+[A-Z][A-Za-z0-9]*\\b");

    private final DocumentLoader loader;
    private final EmbeddingModel embeddings;
    private final ChunkRepository repo;
    private final CareerRagProperties props;

    public IngestionService(DocumentLoader loader, EmbeddingModel embeddings, ChunkRepository repo, CareerRagProperties props) {
        this.loader = loader;
        this.embeddings = embeddings;
        this.repo = repo;
        this.props = props;
    }

    public record IngestRequest(List<String> paths, String strategy, boolean force) {}

    public record IngestReport(int filesScanned, int filesIngested, int filesUnchanged, int filesRemoved,
                               int chunksWritten, long elapsedMs, String strategy, String embeddingModel,
                               List<String> failures) {}

    public IngestReport ingest(IngestRequest request) {
        long started = System.currentTimeMillis();
        List<String> roots = request.paths() == null || request.paths().isEmpty()
                ? props.ingest().paths() : request.paths();
        if (roots == null || roots.isEmpty()) {
            throw new IllegalArgumentException("No paths given. Pass paths, or set careerrag.ingest.paths in config/application.yml");
        }
        String strategy = request.strategy() == null || request.strategy().isBlank()
                ? props.chunking().strategy() : request.strategy();
        Chunker chunker = Chunker.forStrategy(strategy, props.chunking().maxWords(), props.chunking().overlapWords());

        List<Path> files = new ArrayList<>();
        List<String> normalisedRoots = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        for (String root : roots) {
            Path p = Path.of(root).toAbsolutePath().normalize();
            if (!Files.exists(p)) {
                failures.add(root + ": path does not exist");
                continue;
            }
            // trailing separator so a root "C:\proj" does not also match "C:\proj2" when pruning deleted files
            normalisedRoots.add(Files.isDirectory(p) ? p + p.getFileSystem().getSeparator() : p.toString());
            files.addAll(collect(p));
        }

        int ingested = 0, unchanged = 0, chunksWritten = 0;
        Set<String> seen = new HashSet<>();
        for (Path file : files) {
            // mark as seen before loading, so a file that fails this time keeps its previous version
            seen.add(file.toAbsolutePath().normalize().toString());
            try {
                LoadedDocument doc = loader.load(file);
                String text = TextSanitizer.sanitize(doc.text(), props.ingest().redactPii());
                if (text.isBlank()) continue;
                LoadedDocument clean = new LoadedDocument(doc.sourcePath(), doc.type(), doc.title(), doc.extension(), text);
                String hash = sha256(strategy + "|" + props.chunking().maxWords() + "|" + embeddings.name() + "|" + text);

                var existing = repo.findDocument(clean.sourcePath());
                if (!request.force() && existing.isPresent() && existing.get().contentHash().equals(hash)) {
                    unchanged++;
                    continue;
                }
                List<Chunk> chunks = chunker.chunk(clean);
                if (chunks.isEmpty()) continue;

                // Contextual chunk header: the embedding sees which file/section a chunk came from,
                // so a bare method body still "knows" it belongs to e.g. PaymentService.java.
                List<String> toEmbed = chunks.stream().map(c -> contextualText(clean, c)).toList();
                List<float[]> vectors = embeddings.embed(toEmbed, EmbeddingModel.Task.DOCUMENT);

                List<ChunkRepository.NewChunk> rows = new ArrayList<>(chunks.size());
                for (int i = 0; i < chunks.size(); i++) {
                    Chunk c = chunks.get(i);
                    rows.add(new ChunkRepository.NewChunk(c.index(), c.heading(), c.content(),
                            searchText(clean, c), estimateTokens(c.content()), vectors.get(i)));
                }
                repo.replaceDocument(clean.sourcePath(), clean.type().name(), clean.title(), hash, chunker.name(), rows);
                ingested++;
                chunksWritten += rows.size();
                log.info("Ingested {} ({} chunks)", clean.sourcePath(), rows.size());
            } catch (Exception e) {
                failures.add(file + ": " + e.getMessage());
                log.warn("Failed to ingest {}: {}", file, e.toString());
            }
        }
        int removed = repo.deleteDocumentsNotIn(seen, normalisedRoots);
        return new IngestReport(files.size(), ingested, unchanged, removed, chunksWritten,
                System.currentTimeMillis() - started, chunker.name(), embeddings.name(), failures);
    }

    private List<Path> collect(Path root) {
        Set<String> include = new HashSet<>(lower(props.ingest().includeExtensions()));
        Set<String> excludeDirs = new HashSet<>(lower(props.ingest().excludeDirs()));
        Set<String> excludeFiles = new HashSet<>(lower(props.ingest().excludeFiles()));
        List<Path> out = new ArrayList<>();
        if (Files.isRegularFile(root)) {
            out.add(root);
            return out;
        }
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    String name = dir.getFileName() == null ? "" : dir.getFileName().toString().toLowerCase(Locale.ROOT);
                    return !dir.equals(root) && excludeDirs.contains(name) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                    String ext = DocumentLoader.extension(name);
                    boolean secretLooking = name.startsWith(".env") || name.endsWith(".pem") || name.endsWith(".key");
                    if (include.contains(ext) && !excludeFiles.contains(name) && !name.endsWith(".min.js")
                            && !secretLooking && attrs.size() <= props.ingest().maxFileBytes()) {
                        out.add(file);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw new IllegalStateException("Could not walk " + root, e);
        }
        return out;
    }

    static String contextualText(LoadedDocument doc, Chunk c) {
        String section = c.heading() == null ? "" : " | Section: " + c.heading();
        return "Source: " + doc.title() + " (" + doc.type().name().toLowerCase(Locale.ROOT) + ")" + section + "\n" + c.content();
    }

    /** Adds the file name and camelCase identifiers split into words, so "outbox" matches OutboxEventPublisher. */
    static String searchText(LoadedDocument doc, Chunk c) {
        StringBuilder sb = new StringBuilder(doc.title()).append('\n');
        if (c.heading() != null) sb.append(c.heading()).append('\n');
        sb.append(c.content()).append('\n');
        Matcher m = CAMEL.matcher(doc.title() + " " + c.content());
        Set<String> seen = new HashSet<>();
        while (m.find()) {
            String id = m.group();
            if (seen.add(id)) sb.append(id.replaceAll("([a-z0-9])([A-Z])", "$1 $2")).append(' ');
        }
        return sb.toString();
    }

    static int estimateTokens(String text) {
        return (int) Math.ceil(text.length() / 4.0); // ~4 characters per token for English and code
    }

    private static List<String> lower(List<String> in) {
        return in == null ? List.of() : in.stream().map(s -> s.toLowerCase(Locale.ROOT)).toList();
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
