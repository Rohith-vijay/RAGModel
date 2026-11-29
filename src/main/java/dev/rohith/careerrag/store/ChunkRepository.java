package dev.rohith.careerrag.store;

import dev.rohith.careerrag.retrieval.RetrievedChunk;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Repository
public class ChunkRepository {

    /** Words too generic to help keyword search on questions like "which project uses X?" */
    private static final Set<String> QUERY_STOPWORDS = Set.of("which", "what", "where", "when", "how", "does", "did",
            "project", "projects", "use", "used", "uses", "using", "my", "i", "me", "the", "a", "an", "is", "are",
            "in", "of", "to", "and", "or", "for", "with", "do", "have", "has", "that", "this", "it");

    private final JdbcTemplate jdbc;

    public ChunkRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record StoredDocument(long id, String contentHash) {}

    public record NewChunk(int index, String heading, String content, String searchText, int tokenCount, float[] embedding) {}

    public Optional<StoredDocument> findDocument(String sourcePath) {
        return jdbc.query("SELECT id, content_hash FROM documents WHERE source_path = ?",
                (rs, i) -> new StoredDocument(rs.getLong("id"), rs.getString("content_hash")), sourcePath).stream().findFirst();
    }

    /** Replaces a document and all its chunks atomically, so a failed re-ingest never leaves half a document. */
    @Transactional
    public void replaceDocument(String sourcePath, String docType, String title, String hash, String strategy,
                                List<NewChunk> chunks) {
        jdbc.update("DELETE FROM documents WHERE source_path = ?", sourcePath);
        Long docId = jdbc.queryForObject(
                "INSERT INTO documents (source_path, doc_type, title, content_hash, chunk_strategy) VALUES (?,?,?,?,?) RETURNING id",
                Long.class, sourcePath, docType, title, hash, strategy);
        jdbc.batchUpdate(
                "INSERT INTO chunks (document_id, chunk_index, heading, content, search_text, token_count, embedding) "
                        + "VALUES (?,?,?,?,?,?, ?::vector)",
                chunks, 200, (ps, c) -> {
                    ps.setLong(1, docId);
                    ps.setInt(2, c.index());
                    ps.setString(3, c.heading());
                    ps.setString(4, c.content());
                    ps.setString(5, c.searchText());
                    ps.setInt(6, c.tokenCount());
                    ps.setString(7, toVectorLiteral(c.embedding()));
                });
    }

    public int deleteDocumentsNotIn(Set<String> keepPaths, List<String> underRoots) {
        int deleted = 0;
        for (String root : underRoots) {
            List<String> existing = jdbc.queryForList(
                    "SELECT source_path FROM documents WHERE source_path LIKE ?", String.class, escapeLike(root) + "%");
            for (String path : existing) {
                if (!keepPaths.contains(path)) deleted += jdbc.update("DELETE FROM documents WHERE source_path = ?", path);
            }
        }
        return deleted;
    }

    public void deleteAll() {
        jdbc.update("DELETE FROM documents");
    }

    private static final String SELECT_COLUMNS =
            "c.id, c.heading, c.content, d.source_path, d.doc_type, d.title";

    private static final RowMapper<RetrievedChunk> BASE_MAPPER = (rs, i) -> new RetrievedChunk(
            rs.getLong("id"), rs.getString("source_path"), rs.getString("doc_type"), rs.getString("title"),
            rs.getString("heading"), rs.getString("content"), rs.getDouble("score"), new LinkedHashMap<>());

    /** Dense retrieval: cosine distance (<=>) over the HNSW index. Score = cosine similarity. */
    public List<RetrievedChunk> denseSearch(float[] queryEmbedding, int limit) {
        String vec = toVectorLiteral(queryEmbedding);
        return jdbc.query("SELECT " + SELECT_COLUMNS + ", 1 - (c.embedding <=> ?::vector) AS score "
                        + "FROM chunks c JOIN documents d ON d.id = c.document_id "
                        + "ORDER BY c.embedding <=> ?::vector LIMIT ?",
                BASE_MAPPER, vec, vec, limit);
    }

    /**
     * Sparse retrieval: PostgreSQL full-text search. Query terms are OR-ed (natural questions rarely contain
     * every term of a passage) and ranked with ts_rank_cd, which rewards terms appearing close together.
     */
    public List<RetrievedChunk> keywordSearch(String query, int limit) {
        String tsQuery = toOrTsQuery(query);
        if (tsQuery.isEmpty()) return List.of();
        return jdbc.query("SELECT " + SELECT_COLUMNS + ", ts_rank_cd(c.tsv, q, 1) AS score "
                        + "FROM chunks c JOIN documents d ON d.id = c.document_id, to_tsquery('english', ?) q "
                        + "WHERE c.tsv @@ q ORDER BY score DESC LIMIT ?",
                BASE_MAPPER, tsQuery, limit);
    }

    public Map<String, Object> stats() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("documents", jdbc.queryForObject("SELECT count(*) FROM documents", Long.class));
        out.put("chunks", jdbc.queryForObject("SELECT count(*) FROM chunks", Long.class));
        out.put("avgTokensPerChunk", jdbc.queryForObject("SELECT coalesce(round(avg(token_count)),0) FROM chunks", Long.class));
        Map<String, Long> byType = new LinkedHashMap<>();
        jdbc.query("SELECT doc_type, count(*) n FROM documents GROUP BY doc_type ORDER BY n DESC",
                rs -> { byType.put(rs.getString("doc_type"), rs.getLong("n")); });
        out.put("documentsByType", byType);
        Map<String, Long> byStrategy = new LinkedHashMap<>();
        jdbc.query("SELECT chunk_strategy, count(*) n FROM documents GROUP BY chunk_strategy",
                rs -> { byStrategy.put(rs.getString("chunk_strategy"), rs.getLong("n")); });
        out.put("documentsByChunkStrategy", byStrategy);
        return out;
    }

    static String toOrTsQuery(String query) {
        List<String> terms = new ArrayList<>();
        for (String t : query.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            if (t.length() >= 2 && !QUERY_STOPWORDS.contains(t) && !terms.contains(t)) terms.add(t);
        }
        return String.join(" | ", terms);
    }

    static String toVectorLiteral(float[] v) {
        StringBuilder sb = new StringBuilder(v.length * 10).append('[');
        for (int i = 0; i < v.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(v[i]);
        }
        return sb.append(']').toString();
    }

    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
