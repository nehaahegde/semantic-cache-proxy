# Configuration

Precedence: environment variable (`upstream.url` -> `UPSTREAM_URL`) > `-D` system property > external file given with `-Dsemcache.config=/path/file.properties` > the bundled `semcache.properties`.

| Property | Default | Meaning |
|---|---|---|
| `upstream.url` | `https://api.openai.com` | Base address of the OpenAI-compatible provider |
| `upstream.api.key` | empty | Key used only when the client sends no `Authorization` header |
| `upstream.timeout.seconds` | `120` | Upstream request timeout |
| `cache.max.entries` | `10000` | Maximum cached answers (least recently used are removed) |
| `cache.ttl.seconds` | `86400` | Lifetime of a cached answer |
| `cache.conversation.mode` | `single` | `single` = only first-turn questions, `context` = identical earlier conversation required, `last` = last message only (risky) |
| `cache.tenant.header` | `X-Tenant-Id` | Requests with this header get a private cache partition |
| `cache.persist` | `true` | Save cached answers to disk |
| `cache.persist.file` | empty | Defaults to `<rag.data.dir>/semcache.cache` |
| `embedding.model.path` | empty | ONNX embedding model |
| `embedding.vocab.path` | empty | `vocab.txt` of the embedding model |
| `embedding.max.tokens` | `128` | Token limit for embedding input |
| `verifier.model.path` | empty | ONNX cross-encoder |
| `verifier.vocab.path` | empty | Defaults to the embedding vocabulary |
| `verifier.threshold` | `-1` | `-1` = verifier default (0.80 ONNX, 0.60 lexical fallback) |
| `threshold.default.upper` | `0.92` | Upper threshold until enough observations exist |
| `threshold.floor`, `threshold.ceiling` | `0.60`, `0.99` | Limits for the adaptive upper threshold |
| `threshold.band` | `0.12` | Grey-zone width below the upper threshold |
| `threshold.target.precision` | `0.95` | Wilson lower-bound target |
| `threshold.window` | `500` | Sliding window size |
| `threshold.min.samples` | `30` | Observations needed before fitting |
| `shadow.sample.rate` | `0.05` | Share of hits re-asked in the background |
| `label.response.threshold` | `0.80` | Cosine similarity of two answers to call them equivalent |
| `admin.token` | empty | If set, `X-Admin-Token` is required for admin and upload endpoints |
| `cost.per.1k.tokens` | `0.002` | Blended price used by the savings popup |
| `cost.currency` | `$` | Currency symbol in the popup |
| `stream.replay.delay.ms` | `0` | Pause between replayed stream chunks |
| `rag.model` | `openai/gpt-oss-20b` | Chat model used by the website assistant |
| `rag.top.k` | `4` | Data chunks sent with each question |
| `rag.chunk.chars` | `500` | Chunk size in characters |
| `rag.min.relevance` | `0.30` | Below this the fallback message is returned without an LLM call |
| `rag.fallback.message` | see file | Message for out-of-scope questions |
| `rag.rate.limit.per.min` | `30` | Per-client limit on `/kb/ask` |
| `rag.allowed.origin` | `*` | Origin allowed to call `/kb/ask` from a browser |
| `rag.data.dir` | `<user home>/semcache-kb` | Where site data and the saved cache live |
| `rag.prewarm` | `true` | Generate example questions at upload (uses LLM calls once) |
| `rag.prewarm.delay.ms` | `2000` | Pause between those calls |
