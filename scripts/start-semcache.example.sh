#!/usr/bin/env bash
# Example start script for Linux/macOS. Copy it, edit the paths, and keep your real key out of git.
export CATALINA_HOME=/opt/apache-tomcat-10.1
export UPSTREAM_URL=https://api.groq.com/openai
export UPSTREAM_API_KEY="$(cat groq-key.txt)"
export EMBEDDING_MODEL_PATH=$HOME/models/emb/model.onnx
export EMBEDDING_VOCAB_PATH=$HOME/models/emb/vocab.txt
export VERIFIER_MODEL_PATH=$HOME/models/ce/model.onnx
"$CATALINA_HOME/bin/catalina.sh" run
