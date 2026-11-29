CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE documents (
    id            BIGSERIAL PRIMARY KEY,
    source_path   TEXT        NOT NULL UNIQUE,
    doc_type      VARCHAR(20) NOT NULL,
    title         TEXT        NOT NULL,
    content_hash  CHAR(64)    NOT NULL,
    chunk_strategy VARCHAR(20) NOT NULL,
    ingested_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE chunks (
    id           BIGSERIAL PRIMARY KEY,
    document_id  BIGINT  NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
    chunk_index  INT     NOT NULL,
    heading      TEXT,
    content      TEXT    NOT NULL,
    -- text used for keyword search: heading + content + camelCase identifiers split into words
    search_text  TEXT    NOT NULL,
    token_count  INT     NOT NULL,
    embedding    vector(768) NOT NULL,
    tsv          tsvector GENERATED ALWAYS AS (to_tsvector('english', search_text)) STORED
);

-- Approximate nearest neighbour index for dense (semantic) search
CREATE INDEX idx_chunks_embedding ON chunks USING hnsw (embedding vector_cosine_ops);
-- Inverted index for sparse (keyword) search
CREATE INDEX idx_chunks_tsv ON chunks USING gin (tsv);
CREATE INDEX idx_chunks_document ON chunks (document_id);
