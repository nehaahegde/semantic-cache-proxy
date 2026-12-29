# HTTP API

## Proxy

`ANY /proxy/{path}` is forwarded to `{upstream.url}/{path}`. Chat requests (`POST`, JSON body with `messages` or a simple `prompt` field) are cached; others pass through unchanged.

Response headers: `X-SemCache` (`HIT`, `MISS` or `BYPASS`); on a hit also `X-SemCache-Tier` (`EXACT`, `EMBEDDING`, `CROSS_ENCODER`), `X-SemCache-Similarity` and `X-SemCache-Entry`.

```
curl http://localhost:8080/proxy/v1/chat/completions \
  -H "Content-Type: application/json" \
  -d '{"model":"openai/gpt-oss-20b","messages":[{"role":"user","content":"How do I reset my password?"}]}'
```

Streaming requests (`"stream": true` on `/chat/completions`) are supported.

## Statistics and administration

| Endpoint | Description |
|---|---|
| `GET /semcache/health` | Liveness check |
| `GET /semcache/stats` | Full counters and adaptive thresholds (needs `X-Admin-Token` if set) |
| `GET /semcache/public-stats` | Aggregate numbers for the savings popup (no questions or answers) |
| `POST /semcache/feedback` | `{"entryId":"...","similarity":0.91,"correct":false}` |
| `POST /semcache/clear` | Empties the cache in memory and on disk (needs token if set) |

## Website assistant

| Endpoint | Description |
|---|---|
| `POST /kb/ask` | `{"site":"id","question":"..."}` returns `answer`, `source` (`cache`, `llm`, `no-context`), `tier`, `similarity`, `nearSimilarity`, `lowerThreshold`. Rate-limited per client. |
| `POST /kb/upload?site=&format=&name=&title=&prewarm=` | Body = file bytes, text or a URL. `format`: `auto`, `text`, `markdown`, `csv`, `json`, `html`, `pdf`, `url`, `paste`. Needs the admin token if set. |
| `GET /kb/sites` | Lists sites with chunk counts and preparation progress |
| `POST /kb/delete?site=` | Deletes a site's data |
