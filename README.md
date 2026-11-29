# CareerRAG

A retrieval-augmented generation (RAG) system, built from first principles in **Java 21 + Spring Boot 3 + PostgreSQL/pgvector**, that learns from your own resume, source code and docs and then:

- **Answers questions with citations**: "How did I make payments idempotent?" → answer grounded in your actual code, every sentence cited.
- **Job-description match**: paste a JD and get a match score, skill-by-skill evidence (strong / partial / missing), **tailored resume bullets that cite the code they are based on**, and a learning plan with mini-projects for each gap.
- **Interview prep**: questions an interviewer would ask about *your* projects (design, trade-offs, failure modes), with answer outlines from your code.
- **Evaluation harness**: Hit@k, Recall@k, MRR and latency for four retrieval strategies, plus LLM-judged faithfulness, so improvements are measured, not guessed.

## Architecture

```
            ┌──────────── ingest ────────────┐
 files ──▶ load (PDFBox / text) ──▶ redact secrets & PII ──▶ chunk (structure-aware | fixed)
                                                                │
                              contextual header + embed (Gemini / Ollama / offline)
                                                                ▼
                          PostgreSQL: chunks(embedding vector(768) HNSW, tsv tsvector GIN)
                                                                │
            ┌──────────── query ─────────────┐                  │
 question ─▶ dense search (cosine, HNSW) ──┐                    │
           ─▶ keyword search (FTS, ts_rank_cd) ─▶ Reciprocal Rank Fusion ─▶ LLM rerank ─▶ top-k
                                                                                       │
                                     prompt with numbered passages ─▶ LLM ─▶ cited answer / JSON
```

| Concern | Where | What to look at |
|---|---|---|
| Chunking | `chunking/StructureAwareChunker` | Markdown by heading path, code by declaration (annotations kept with methods), resumes by section |
| Safety | `ingest/TextSanitizer` | Secrets always redacted; e-mail/phone redacted before anything is sent to an API |
| Incremental ingest | `ingest/IngestionService` | SHA-256 content hash per file → unchanged files skipped; deleted files pruned |
| Keyword search | `V1__init.sql`, `ChunkRepository` | Generated `tsvector`, camelCase split so "outbox" finds `OutboxPublisher` |
| Dense search | `ChunkRepository.denseSearch` | pgvector `<=>` cosine distance over an HNSW index |
| Fusion | `retrieval/ReciprocalRankFusion` | Rank-based, so incomparable scores can be combined |
| Reranking | `retrieval/HybridRetriever` | LLM scores the candidate pool; falls back to fused order on failure |
| Grounding | `rag/RagService`, `career/CareerService` | Numbered passages + "cite or say it's missing" prompts; JSON outputs |
| Evaluation | `eval/EvalService`, `eval/golden-set.json` | Per-mode IR metrics, per-question misses, LLM-as-judge faithfulness |
| Providers | `llm/*` | Gemini REST, Ollama (fully local), offline hashing embeddings (tests, no key) |

## Run it

Prerequisites: Java 21, Maven, Docker.

```powershell
docker compose up -d postgres
```

Get a free Gemini API key at https://aistudio.google.com/apikey, then:

```powershell
$env:GEMINI_API_KEY = "your-key"; mvn spring-boot:run
```

Open http://localhost:8777, go to **Ingest**, and click **Ingest** (it uses the paths in `config/application.yml`). Then try **Ask**, **Job match**, **Interview prep** and **Evaluate**.

Other providers:

- **No key at all:** just run `mvn spring-boot:run`. Offline mode uses lexical hashing embeddings and shows evidence instead of generated answers.
- **Fully local LLM:** run `docker compose --profile local-llm up -d`, pull the models (see `docker-compose.yml`), then run with `$env:CAREERRAG_PROVIDER = "ollama"`.

Switching embedding provider changes the vector space, so re-ingest after switching (the content hash includes the model name, so a normal ingest re-embeds automatically).

**What gets sent where:** with Gemini, chunk text is sent to Google's API for embedding and answering. Secrets (API keys, passwords, private keys) are always redacted first, and e-mail addresses and phone numbers are redacted by default (`careerrag.ingest.redact-pii`). Use the Ollama provider if nothing should leave your machine.

Tests (run a real pgvector container through Testcontainers, no API key needed):

```powershell
mvn test
```

## Experiments worth running (and putting on your resume)

1. **Retrieval strategy:** run **Evaluate**. Compare DENSE vs KEYWORD vs HYBRID vs HYBRID_RERANK on MRR and Recall@5.
2. **Chunking:** ingest with strategy `fixed` + force, evaluate, then `structure` + force, evaluate. Same corpus, same questions, one variable changed.
3. **Embedding model:** offline hashing vs Gemini vs `nomic-embed-text`. This shows what "semantic" search actually buys you.
4. **Faithfulness:** tick "include generation" to have an LLM judge check every claim against its sources.

Reports are written to `eval/reports/`. Every time CareerRAG answers something wrongly, add that question to `eval/golden-set.json`: the eval set is a living regression suite.

## Results

First evaluation run (29 Nov 2026): 22-question golden set over an index of 375 documents split into 1,054 structure-aware chunks. This run used the offline hashing embeddings, so "dense" here is not yet semantic search.

| Mode (k=5) | Hit@5 | Recall@5 | MRR | p95 latency |
| --- | --- | --- | --- | --- |
| Dense | 0.41 | 0.39 | 0.292 | 20 ms |
| Keyword | 0.68 | 0.57 | 0.467 | 16 ms |
| **Hybrid (RRF)** | **0.77** | **0.68** | 0.439 | 26 ms |

What it shows:

- Hybrid retrieval finds a relevant chunk most often (Hit@5 0.77 against 0.41 for dense-only and 0.68 for keyword-only).
- Keyword search still ranks its hits slightly higher (MRR 0.467 against 0.439), which is the gap LLM reranking is meant to close.
- Questions about rate limiting, webhooks and OAuth2 were missed by every mode; they point at how those files are chunked and labelled.

Next: rerun with Gemini embeddings and the HYBRID_RERANK mode.

## Troubleshooting

- **Port in use:** CareerRAG defaults to port 8777 so it can run next to your other Spring Boot apps. Override it with `$env:PORT = "9000"`.
- **`Unable to establish loopback connection` at startup:** the JDK creates a Unix-domain socket in `%TEMP%`, which can fail when TEMP is an 8.3 short path (common when the Windows user name contains a space). Create `C:\Temp`, then run `mvn spring-boot:run "-Dspring-boot.run.jvmArguments=-Djdk.net.unixdomain.tmpdir=C:\Temp"`.
- **Switched embedding provider and results look random:** vectors from different models aren't comparable, so run Ingest again (a normal ingest re-embeds when the model changes).
