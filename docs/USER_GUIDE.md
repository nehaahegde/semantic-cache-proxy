# SemCache user guide (detailed features)

A WAR-packaged reverse proxy that sits between your website's chatbot and the LLM provider.
Equivalent questions ("How do I reset my password?" / "I forgot my password") are answered from cache in milliseconds; everything else is forwarded to the LLM and cached.

Only Java + Jakarta EE (Servlet 6, JSON-P) + JDK `HttpClient`; ONNX Runtime's Java API for local models. No Spring, no Python at runtime, no external LLM judge.

## How it works
```
chatbot UI ──► /proxy/v1/chat/completions ──► [ Tier 0 exact ] ─hit─► cached answer
                                              [ Tier 1 embedding cosine ≥ upper ] ─hit─►
                                              [ Tier 2 grey zone → local cross-encoder ] ─hit─►
                                              miss ─► real LLM ─► cache ─► answer
```
* **Adaptive threshold** (`AdaptiveThreshold`): sliding window of (similarity, correct?) observations → isotonic regression (PAV, non-parametric) → lowest similarity whose Wilson lower-bound precision ≥ target (default 95%). Old data rolls out of the window, so it follows concept drift.
* **Self-labelling, no LLM judge**: (a) every *near-miss* is answered by the LLM anyway, so its fresh answer is compared with the candidate's cached answer using local embeddings; (b) a sample (`shadow.sample.rate`) of cache hits is re-queried in the background; wrong entries are evicted and replaced; (c) optional thumbs-up/down endpoint.

## 1. Build
Requires JDK 17+ and Maven.
```
mvn clean package          # -> target/semcache.war
```

## 2. Run
Deploy `target/semcache.war` to **Tomcat 10.1+** (Jakarta namespace; Jetty 12 / WildFly 27+ also work).
Fastest: rename to `ROOT.war` and copy into `$TOMCAT/webapps/`, then start Tomcat.

Configure with environment variables (or edit `src/main/resources/semcache.properties`, or `-Dsemcache.config=/path/my.properties`).
Env var name = property name upper-cased with dots → underscores:
```
export UPSTREAM_URL=https://api.openai.com
export UPSTREAM_API_KEY=sk-...        # only used if the client sends no Authorization header
```
Runs immediately with built-in fallback models (lexical – good for testing). For real semantic accuracy add the ONNX models (step 3).

## 3. (Recommended) Add local ONNX models – one-time export
```
pip install "optimum[onnxruntime]"
optimum-cli export onnx --model sentence-transformers/all-MiniLM-L6-v2 emb/
optimum-cli export onnx --model cross-encoder/stsb-TinyBERT-L-4 ce/
```
Then set (vocab.txt is produced by the export):
```
export EMBEDDING_MODEL_PATH=/models/emb/model.onnx
export EMBEDDING_VOCAB_PATH=/models/emb/vocab.txt
export VERIFIER_MODEL_PATH=/models/ce/model.onnx
```
Any BERT-uncased-vocab embedding model / cross-encoder works.

## 4. Embed into your website
Point your chatbot's API base URL to the proxy – no front-end code changes:
```
OpenAI SDK / fetch:  baseURL = "https://your-host/proxy/v1"
```
Requests to `/proxy/<path>` are forwarded to `UPSTREAM_URL/<path>`. Non-chat or non-cacheable requests (streaming, tools, images) pass through untouched.
Also accepts simple bodies like `{"prompt": "..."}` / `{"query": "..."}` / `{"message": "..."}`.
Per-user/tenant isolation: send header `X-Tenant-Id: <id>` (separate cache partition).
`cache.conversation.mode`: `single` (default, only first-turn questions), `context`, `last` – see properties file.

## 5. Test without an API key
```
java src/test/java/MockLlm.java 9000                 # fake LLM, 1.5 s latency
export UPSTREAM_URL=http://localhost:9000            # then start Tomcat
Q() { curl -si localhost:8080/proxy/v1/chat/completions -H 'Content-Type: application/json' \
  -d "{\"model\":\"m\",\"messages\":[{\"role\":\"user\",\"content\":\"$1\"}]}" | grep -iE 'x-semcache|HTTP/'; }
Q "How do I reset my password?"      # X-SemCache: MISS  (~1.5 s)
Q "How do I reset my password?"      # HIT, Tier EXACT   (ms)
Q "I forgot my password"             # HIT, Tier EMBEDDING / CROSS_ENCODER
```
(Use `/proxy` = `/semcache/proxy` path prefix if you did not deploy as ROOT.)

## 5b. Savings popup (JavaScript widget)
Add one line to any page (it is served by the WAR itself):
```html
<script src="https://your-host/semcache-widget.js"></script>
```
A green **Savings** button appears bottom-right; clicking it opens a popup with **LLM cost reduction %**, **LLM calls avoided %**, **faster-response %**, hit rate, estimated money and tokens saved, cached-vs-LLM latency, and a short list of benefits. It refreshes every 10 s. Try it at `/demo.html`.
Options (script attributes): `data-position="left"`, `data-refresh="30"`, `data-title="..."`, `data-endpoint="https://.../semcache/public-stats"`.
Set your real LLM price with `COST_PER_1K_TOKENS` (default 0.002) and `COST_CURRENCY`. Tokens are estimated as characters/4, so treat money figures as estimates.
The numbers are net of the cache's own overhead (background verification calls count as spend). The widget reads `GET /semcache/public-stats`, which returns aggregate counters only (no questions or answers) and is open to any origin.

## 5c. Streaming (chat apps that type answers word by word)
Requests with `"stream": true` to `/chat/completions` are now cached too:
* **Miss:** events are relayed to the client live; when the stream finishes cleanly (`[DONE]`), the assembled answer is cached. Interrupted streams and error replies are never cached.
* **Hit:** the cached answer is replayed as OpenAI-style `chat.completion.chunk` events (headers `X-SemCache: HIT`). Optional pacing: `STREAM_REPLAY_DELAY_MS` (default 0).
* One cached entry serves both streaming and non-streaming requests.
* Other streaming APIs (non-OpenAI event formats) pass through uncached. The final `usage` chunk (`stream_options.include_usage`) is not replayed on hits.
Test: `curl -N http://localhost:8080/proxy/v1/chat/completions -H "Content-Type: application/json" -d @s1.json` where `s1.json` contains `"stream":true`; repeat with a reworded question and look for `X-SemCache: HIT` (use `-i`).

## 5d. Built-in demo chat
Open `/chat.html` for a small streaming chat page that goes through the proxy, shows HIT/MISS per answer and embeds the savings widget. No install needed.

## 5e. Website chatbot that answers only from the site's own data
SemCache can also *be* the chatbot: the site supplies its data, visitors ask questions, answers come only from that data, and the semantic cache removes repeated LLM calls.
1. Open `/kb-admin.html`. Enter a site id (e.g. `acme`), choose what you are adding (files auto-detected, text, Markdown, CSV, JSON, PDF, web page link, or pasted text) and upload. Try `sample-data/acme-store-faq.txt`.
2. Click **Test chat**, or embed on any page: `<script src="http://YOUR-SERVER/semcache-chatbot.js" data-site="acme" data-title="Ask us"></script>`
3. How it answers: cache check first (hit = no LLM call) -> otherwise the best matching data pieces are sent to the LLM with the rule "answer only from this context" -> off-topic questions (best match below `rag.min.relevance`) get the fallback message with no LLM call. The cache is tied to the data version, so uploading new data retires old answers.
**Example questions (better recall, same safety):** at upload, the LLM writes about 6 differently worded questions with short answers for each data piece, once. They are saved with the site data and pre-loaded into the cache at every start, so more wordings are recognised WITHOUT loosening any matching threshold. Tick/untick "Generate example questions" on the upload page (or set `RAG_PREWARM=false`). It runs in the background (progress shows in the Websites table); the one-time token cost is shown separately in the savings popup. Use `data-debug="true"` on the chatbot script to see, under each answer, whether it came from the cache and how close the nearest earlier question was.
Settings: `RAG_MODEL`, `RAG_TOP_K`, `RAG_MIN_RELEVANCE`, `RAG_ALLOWED_ORIGIN`, `RAG_RATE_LIMIT_PER_MIN`, `RAG_DATA_DIR`. Data is saved under `<user home>/semcache-kb` and reloaded at start-up.
Security: set `ADMIN_TOKEN` before exposing the server; it protects uploads, deletes and the data list. Web page links to private/local addresses are refused. `/kb/ask` is rate-limited per IP.
PDF: uncomment the PDFBox block in `pom.xml` and rebuild (optional, untested here).
Limits: "only from the data" is enforced by instructions plus the relevance check, not guaranteed; web pages that need JavaScript to show content cannot be read.

## 5f. Saved cache (survives restarts)
Cached answers are saved to `<user home>/semcache-kb/semcache.cache` (change with `CACHE_PERSIST_FILE`, turn off with `CACHE_PERSIST=false`) and re-loaded at start-up; look for the log line `Restored N cached answers from disk`. Vectors are saved too, so start-up is fast; if you change the embedding model they are recomputed automatically. The file is compacted at each start, entries older than `CACHE_TTL_SECONDS` are dropped, and `POST /semcache/clear` also empties the saved copy. The file contains visitors' questions in plain text, so protect it like any data file or switch persistence off.

## 6. Operate
| Endpoint | Purpose |
|---|---|
| `GET /semcache/health` | liveness |
| `GET /semcache/stats` | hit rate, tier split, latencies, est. tokens saved, current adaptive thresholds |
| `POST /semcache/feedback` | `{"entryId":"<X-SemCache-Entry header>","similarity":0.91,"correct":false}` |
| `POST /semcache/clear` | flush cache |

Set `ADMIN_TOKEN` to require header `X-Admin-Token` on `/stats` and `/clear`.
Response headers on hits: `X-SemCache`, `X-SemCache-Tier`, `X-SemCache-Similarity`, `X-SemCache-Entry`.

## Layout
```
kb/      KnowledgeBase, KnowledgeStore, Chunker, DocumentLoader, RagService (website chatbot)
core/    SemanticCache (tiered lookup + learning), QueryExtractor, SseUtil (streaming), UpstreamClient, Metrics
adapt/   AdaptiveThreshold (sliding window + PAV isotonic fit)
embed/   OnnxEmbedder, HashingEmbedder (fallback)
verify/  OnnxCrossEncoder, LexicalVerifier (fallback)
nlp/     WordPieceTokenizer (pure Java)
store/   VectorStore (in-memory, TTL + LRU), CacheEntry
web/     ProxyServlet, AdminServlet, AppLifecycle, AppContext
webapp/  semcache-widget.js (savings popup), demo.html
```

## Known limits
In-memory cache (lost on restart; brute-force search is fine to ~50k entries – swap `VectorStore` for HNSW/Redis beyond that). Only OpenAI-format streaming is cached. Responses are compared on their first ~128 tokens when self-labelling. Run behind HTTPS and keep the default `single` mode unless you understand the context risks.
