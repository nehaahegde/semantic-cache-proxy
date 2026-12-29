# SemCache: a semantic caching proxy for AI chatbots

![Build](https://github.com/YOUR-USERNAME/semantic-cache-proxy/actions/workflows/build.yml/badge.svg)
![Java](https://img.shields.io/badge/Java-17%2B-orange)
![Jakarta EE](https://img.shields.io/badge/Jakarta%20EE-10-blue)
![License](https://img.shields.io/badge/license-MIT-green)

SemCache sits between a website's chatbot and its LLM provider. When a visitor asks something that **means the same** as an earlier question, it answers from a saved copy in milliseconds instead of paying for and waiting on a new LLM call. It is written **only in Java and Jakarta EE** and deploys as one WAR file.

> Course project: *Semantic Caching of AI Chatbots: A Drift-Adaptive, Locally Verified Proxy in Java and Jakarta EE.*

## Features

- **Meaning-based matching.** Sentence embeddings (MiniLM, run locally with ONNX Runtime) instead of exact text.
- **No LLM-as-a-judge.** Borderline matches are verified by a small local cross-encoder (TinyBERT), so checking costs no API calls.
- **Drift-adaptive threshold.** The similarity limit is re-fitted from a sliding window of recent results using isotonic regression and a Wilson lower confidence bound; labels come from near-misses and a 5% sample of hits.
- **Plug and play.** Change the chatbot's API base URL to the proxy. Works with any OpenAI-compatible provider.
- **Streaming.** Streamed answers are relayed live on a miss and replayed as events on a hit.
- **Website assistant.** Upload a site's data (text, Markdown, CSV, JSON, PDF, web page) and get a chatbot that answers **only from that data**, refuses off-topic questions without an LLM call, and uses the cache to keep cost low.
- **Saved cache.** Cached answers are written to disk and reloaded at start-up.
- **Savings dashboard.** A one-line JavaScript popup shows cost reduction, calls avoided and speed-up.

## How it works

![Architecture](docs/images/fig_5_1.png)

For each chat request the proxy extracts the question, picks a cache partition (site, model, tenant) and tries three tiers:

1. **Tier 0:** exact match of the cleaned text.
2. **Tier 1:** embedding cosine similarity at or above the adaptive upper threshold.
3. **Tier 2:** similarity in the grey zone just below it, approved by the local cross-encoder.

Anything else is a miss: the request goes to the LLM, the answer is stored, and the outcome is used to label examples for the threshold estimator. See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Quick start

**You need:** JDK 17+, Maven 3.9+, Apache Tomcat 10.1+, and an API key for an OpenAI-compatible provider (for example a free [Groq](https://console.groq.com) key). Python is needed once to export the two models.

**1. Build**

```
mvn clean package
```

This creates `target/semcache.war`.

**2. Export the models (one time)** - see [docs/MODELS.md](docs/MODELS.md).

```
pip install "optimum[onnxruntime]"
optimum-cli export onnx --model sentence-transformers/all-MiniLM-L6-v2 --task feature-extraction models/emb
optimum-cli export onnx --model cross-encoder/stsb-TinyBERT-L-4 --task text-classification models/ce
```

No models? The proxy still starts with a built-in lexical fallback (good for testing, lower accuracy).

**3. Deploy and run**

Copy `target/semcache.war` to Tomcat as `webapps/ROOT.war`, set the environment variables and start Tomcat. Example scripts are in [scripts/](scripts).

```
# Linux / macOS
export UPSTREAM_URL=https://api.groq.com/openai
export UPSTREAM_API_KEY=your-key
export EMBEDDING_MODEL_PATH=$PWD/models/emb/model.onnx
export EMBEDDING_VOCAB_PATH=$PWD/models/emb/vocab.txt
export VERIFIER_MODEL_PATH=$PWD/models/ce/model.onnx
$CATALINA_HOME/bin/catalina.sh run
```

```
:: Windows
set UPSTREAM_URL=https://api.groq.com/openai
set UPSTREAM_API_KEY=your-key
set EMBEDDING_MODEL_PATH=C:\models\emb\model.onnx
set EMBEDDING_VOCAB_PATH=C:\models\emb\vocab.txt
set VERIFIER_MODEL_PATH=C:\models\ce\model.onnx
%CATALINA_HOME%\bin\catalina.bat run
```

Look for `SemCache ready:` in the log, then open `http://localhost:8080/semcache/health`.

**4. Point your chatbot at the proxy**

```
Base URL:  http://localhost:8080/proxy/v1
```

Check which models your provider offers with `http://localhost:8080/proxy/v1/models`. Responses carry `X-SemCache: HIT|MISS|BYPASS` headers.

**5. Try the demo sites**

Upload a demo site's `data/` files in `http://localhost:8080/kb-admin.html`, serve its `site/` folder (`python -m http.server 5501`) and open it. Details in [demo-websites/README.md](demo-websites/README.md).

## Website assistant

Add one line before `</body>` of any page:

```html
<script src="http://localhost:8080/semcache-chatbot.js" data-site="mysite" data-title="Ask us"></script>
<script src="http://localhost:8080/semcache-widget.js" data-position="left"></script>
```

Upload the site's data at `/kb-admin.html` under the same site id. The bubble then answers only from that data. Answers are cached per site, and uploading new data retires the old answers automatically.

## Configuration

Every setting can be an environment variable (`upstream.url` becomes `UPSTREAM_URL`), a `-D` property or an entry in `semcache.properties`. The full list is in [docs/CONFIGURATION.md](docs/CONFIGURATION.md). The most important ones:

| Setting | Default | Meaning |
|---|---|---|
| `UPSTREAM_URL` | `https://api.openai.com` | LLM provider base address |
| `UPSTREAM_API_KEY` | empty | Used only if the client sends no key |
| `EMBEDDING_MODEL_PATH`, `EMBEDDING_VOCAB_PATH` | empty | Embedding model files |
| `VERIFIER_MODEL_PATH` | empty | Cross-encoder model file |
| `RAG_MODEL` | `openai/gpt-oss-20b` | Model used by the website assistant |
| `ADMIN_TOKEN` | empty | If set, protects admin and upload endpoints |
| `CACHE_PERSIST` | `true` | Save the cache to disk |
| `CACHE_TTL_SECONDS` | `86400` | How long a cached answer stays valid |

## Project structure

```
src/main/java/com/semcache/
  core/      SemanticCache, QueryExtractor, SseUtil, UpstreamClient, Metrics
  adapt/     AdaptiveThreshold (sliding window, isotonic fit, Wilson bound)
  embed/     OnnxEmbedder, HashingEmbedder (fallback)
  verify/    OnnxCrossEncoder, LexicalVerifier (fallback)
  nlp/       WordPieceTokenizer
  store/     VectorStore, CacheEntry, CachePersistence
  kb/        KnowledgeStore, Chunker, DocumentLoader, RagService
  web/       ProxyServlet, AdminServlet, KbServlet, AppContext, AppLifecycle
src/main/webapp/   widgets (savings popup, chat bubble), upload page, demo pages
demo-websites/     three fictional sites (college, hospital, shop) with data files
simulation/        drift simulation used for the paper
docs/              architecture, configuration, models, API, user guide
```

## Evaluation status

Honest summary of what has and has not been measured:

- **Measured (small functional tests):** cached answers returned in 14 to 314 ms against 1.5 to 2.9 s from the LLM (up to 98% faster); between 1 in 4 and 1 in 2 LLM calls avoided in short sessions.
- **Simulated (synthetic):** with a drifting question stream, the adaptive threshold moved from about 0.80 to 0.90 within 32 queries after the change, and kept wrong answers near 3% while a fixed 0.80 threshold stayed near 31%.

  ![Threshold under drift](docs/images/fig_thr.png)

- **Not yet measured:** hit rate and wrong-answer rate on a labelled paraphrase benchmark, and a direct comparison with other semantic caches. There is no formal error guarantee.

## Limitations

- Matching is deliberately strict (an extra LLM call is preferred to a wrong cached answer), so some rewordings are missed.
- Answers that need the models take tens to hundreds of milliseconds on a CPU; under 100 ms is shown only for exact repeats.
- Search is brute force in memory (fine for tens of thousands of entries).
- The saved cache stores visitors' questions as plain text; protect the file or set `CACHE_PERSIST=false`.
- It cannot be used with hosted chatbots whose AI address cannot be changed.
- PDF upload needs the optional PDFBox dependency and is untested.

## Security notes

Never commit API keys. Set `ADMIN_TOKEN` and `RAG_ALLOWED_ORIGIN` before exposing the server, serve it over HTTPS, and keep the key in an environment variable. The chat endpoint is rate-limited per client, and web page loading refuses private network addresses.

## Roadmap

Benchmark study on labelled data, pre-generated example questions (implemented, evaluation pending), approximate nearest-neighbour search and a database-backed cache, stronger verification models, more streaming formats.

## Documentation

[Architecture](docs/ARCHITECTURE.md) · [Configuration](docs/CONFIGURATION.md) · [Models](docs/MODELS.md) · [HTTP API](docs/API.md) · [User guide](docs/USER_GUIDE.md)

## Related work and references

GPTCache (Bang, 2023); vCache (Schroeder et al., ICLR 2026, arXiv:2502.03771); Sentence-BERT (Reimers and Gurevych, 2019); MiniLM (Wang et al., 2020); Poly-encoders (Humeau et al., 2020); concept drift survey (Gama et al., 2014); retrieval-augmented generation (Lewis et al., 2020).

## License

MIT, see [LICENSE](LICENSE).
