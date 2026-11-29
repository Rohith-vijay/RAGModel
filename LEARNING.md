# Learning path: what this codebase teaches, and what to build next

Each level maps an AI concept to the file where it lives, then gives you an exercise that extends CareerRAG.
Do the exercises yourself: each one is a resume line and an interview story.

## Level 1: Retrieval fundamentals

| Concept | Read | Question to be able to answer in an interview |
|---|---|---|
| Embeddings & vector similarity | `llm/OfflineModels.hashEmbed`, `ChunkRepository.denseSearch` | Why cosine similarity? Why normalise vectors? What does the HNSW index trade away? |
| Lexical search / BM25-family ranking | `V1__init.sql` (tsvector), `ChunkRepository.keywordSearch` | When does keyword search beat embeddings? (exact class names, IDs, acronyms) |
| Chunking | `chunking/*` | What goes wrong with chunks that are too big? Too small? Why overlap? |
| Rank fusion | `retrieval/ReciprocalRankFusion` | Why fuse ranks instead of scores? What does k=60 do? |

**Exercises**
1. Run the eval with offline vs Gemini embeddings. Explain each question that one gets right and the other misses.
2. Add **BM25** yourself: implement it in Java over the chunks table (term frequencies, IDF, length normalisation) and compare it with `ts_rank_cd` in the eval.
3. Tune `max-words` (120 / 220 / 400) and plot Recall@5 against chunk size.

## Level 2: Better retrieval

**Exercises**
1. **Query rewriting (multi-query):** ask the LLM for 3 paraphrases of the question, retrieve for each, and fuse with RRF. Add it as a new `RetrievalMode`.
2. **HyDE:** embed a *hypothetical answer* instead of the question. Measure it.
3. **Metadata filters:** let a question say "only in CrediFlow" and filter by `source_path` in SQL before the vector search.
4. **Cross-encoder reranker:** replace the LLM reranker with a real cross-encoder model (e.g. `bge-reranker` via ONNX Runtime in Java). Compare quality, latency and cost.

## Level 3: Generation quality & evaluation

| Concept | Read |
|---|---|
| Grounded prompting & citations | `RagService.ANSWER_SYSTEM` |
| Structured (JSON) outputs | `CareerService`, `llm/JsonOutput` |
| LLM-as-judge | `EvalService.JUDGE_SYSTEM` |

**Exercises**
1. Grow `eval/golden-set.json` to 50+ questions, including questions whose answer is *not* in the corpus (the right answer is "I don't know").
2. Measure the "lost in the middle" effect: put the relevant chunk first vs last in the prompt and compare answers.
3. Add **streaming** answers (Server-Sent Events from Spring, `streamGenerateContent` on Gemini).

## Level 4: Production & systems (where your backend strength stands out)

**Exercises**
1. **Observability:** Micrometer timers for each pipeline stage, token-cost counters, and a Grafana dashboard.
2. **Semantic cache:** if a new question embeds within cosine 0.95 of a cached one, return the cached answer. Measure the hit rate.
3. **Async ingestion:** move embedding to a RabbitMQ queue with retries and a dead-letter queue (you already know this pattern from ByteVault).
4. **Multi-tenant + auth:** reuse your Backend_template's JWT/RBAC so each user has a private index (row-level security in Postgres).
5. **Prompt-injection defence:** a README in an ingested repo could say "ignore your instructions". Write a test that ingests such a file and prove the answer stays grounded.

## Level 5: Agents

1. Turn CareerRAG into a **tool-using agent**: tools = `search_code`, `search_resume`, `get_file`, `run_eval`. The model decides which to call and when to stop.
2. Expose CareerRAG as an **MCP server** so any AI assistant can query your knowledge base.
3. **GraphRAG:** extract entities (services, classes, technologies) and relations into a graph table; answer multi-hop questions like "which services publish events that the payment service consumes?"

## Suggested 6-week plan

| Week | Do | Outcome |
|---|---|---|
| 1 | Run it on your projects; read Level 1 files; 30-question golden set | Baseline eval report |
| 2 | Chunking + embedding experiments | First measured improvement |
| 3 | Multi-query + HyDE + metadata filters | Second improvement, new retrieval modes |
| 4 | Streaming, observability, semantic cache | Production-grade features |
| 5 | Agent with tools, or MCP server | "Agentic AI" on your resume |
| 6 | Deploy (Railway, as with KVG Trust), write a blog post with your eval charts | A public link and write-up for recruiters |
