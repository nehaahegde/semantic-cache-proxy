@echo off
REM Example start script for Windows. Copy it to start-semcache.bat (that name is git-ignored) and edit the paths.
REM Put your API key in groq-key.txt (one line, git-ignored). Never commit a real key.
set "JAVA_HOME=C:\Program Files\Java\jdk-17"
set "CATALINA_HOME=C:\apache-tomcat-10.1.62"
set "UPSTREAM_URL=https://api.groq.com/openai"
set "UPSTREAM_API_KEY="
for /f "usebackq delims=" %%A in ("groq-key.txt") do if not defined UPSTREAM_API_KEY set "UPSTREAM_API_KEY=%%A"
set "EMBEDDING_MODEL_PATH=C:\models\emb\model.onnx"
set "EMBEDDING_VOCAB_PATH=C:\models\emb\vocab.txt"
set "VERIFIER_MODEL_PATH=C:\models\ce\model.onnx"
call "%CATALINA_HOME%\bin\catalina.bat" run
