# Models

SemCache runs two small transformer models locally through ONNX Runtime. Both use the BERT uncased WordPiece vocabulary, which the pure-Java tokenizer reads from `vocab.txt`.

| Role | Model | Approx. size |
|---|---|---|
| Embedding | `sentence-transformers/all-MiniLM-L6-v2` (or `all-MiniLM-L12-v2` for slightly better recall) | 90 MB (L6), 133 MB (L12) |
| Verifier (cross-encoder) | `cross-encoder/stsb-TinyBERT-L-4` | 57 MB |

## Export (one time, needs Python)

```
pip install "optimum[onnxruntime]"
optimum-cli export onnx --model sentence-transformers/all-MiniLM-L6-v2 --task feature-extraction models/emb
optimum-cli export onnx --model cross-encoder/stsb-TinyBERT-L-4 --task text-classification models/ce
```

If `optimum-cli` is not found, use `python -m optimum.commands.optimum_cli export onnx ...` with the same options. Each output folder contains `model.onnx` and `vocab.txt`.

Then set `EMBEDDING_MODEL_PATH`, `EMBEDDING_VOCAB_PATH` and `VERIFIER_MODEL_PATH`.

## Notes

- Models are not stored in this repository (see `.gitignore`).
- Without models the proxy uses a hashing embedder and a lexical verifier. They are useful for testing but are not truly semantic.
- If you change the embedding model, the saved cache recognises the change (a fingerprint of the model file) and recomputes its vectors.
- Other BERT-uncased-vocabulary embedding models and cross-encoders can be used. Models with other tokenizers (for example RoBERTa) are not supported.
