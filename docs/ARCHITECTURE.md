# Architecture

![Architecture](images/fig_5_1.png)

## Request flow

![Tiered lookup](images/fig_3_2_1.png)

1. `ProxyServlet` reads the question, model and system prompt (`QueryExtractor`). Requests with tools, images or several answers, and follow-up turns in the default mode, pass through unchanged.
2. A cache partition key is the SHA-256 of endpoint, model, system prompt and tenant.
3. `SemanticCache.lookup` tries Tier 0 (exact text), Tier 1 (embedding similarity at or above the upper threshold) and Tier 2 (grey zone approved by the cross-encoder).
4. On a miss the request goes to the provider (`UpstreamClient`). Streams are relayed live and stored only if they finish cleanly.
5. Near-misses and a 5% sample of hits are labelled by comparing the cached answer with the fresh one using the local embedder, and the labels feed `AdaptiveThreshold`.

## Adaptive threshold

Observations (similarity, correct or not) go into a sliding window of the latest 500. With at least 30 observations, a monotone curve is fitted by pool-adjacent-violators isotonic regression. For each block the Wilson lower confidence bound of its success rate is computed, and the upper threshold becomes the lowest similarity whose block reaches 0.95, clamped to 0.60 to 0.99.

## Website assistant

![Website assistant flow](images/fig_5_2.png)

`KnowledgeStore` keeps one JSON-lines file per site. `Chunker` and `DocumentLoader` turn uploads into chunks of about 500 characters. `RagService` checks the cache, retrieves the top-k chunks, refuses below the relevance threshold, and otherwise asks the LLM to answer from the chunks only. The cache key includes a fingerprint of the site data. At upload, the LLM can also write example questions with answers per chunk, which are pre-loaded into the cache.

## Persistence

`CachePersistence` appends one JSON line per cached answer (question, answer, vector, creation time) and marker lines for removals. The file is compacted at start-up, expired entries are dropped, and saved vectors are used only while the embedding model file is unchanged.
