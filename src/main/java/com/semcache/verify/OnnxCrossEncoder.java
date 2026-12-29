package com.semcache.verify;

import ai.onnxruntime.*;
import com.semcache.nlp.WordPieceTokenizer;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Cross-encoder (e.g. cross-encoder/stsb-TinyBERT-L-4 exported to ONNX). Scores a (query, query) pair jointly. */
public final class OnnxCrossEncoder implements PairVerifier {
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final WordPieceTokenizer tok;
    private final Set<String> inputs;

    public OnnxCrossEncoder(Path model, Path vocab, int maxTokens) throws Exception {
        this.tok = new WordPieceTokenizer(vocab, maxTokens);
        this.session = env.createSession(model.toString(), new OrtSession.SessionOptions());
        this.inputs = session.getInputNames();
    }

    @Override public double score(String a, String b) {
        WordPieceTokenizer.Encoded enc = tok.encode(a, b);
        try (OnnxTensor ids = OnnxTensor.createTensor(env, new long[][]{enc.ids()});
             OnnxTensor mask = OnnxTensor.createTensor(env, new long[][]{enc.mask()});
             OnnxTensor types = OnnxTensor.createTensor(env, new long[][]{enc.types()})) {
            Map<String, OnnxTensor> in = new HashMap<>();
            in.put("input_ids", ids);
            in.put("attention_mask", mask);
            if (inputs.contains("token_type_ids")) in.put("token_type_ids", types);
            try (OrtSession.Result r = session.run(in)) {
                float[] logits = ((float[][]) r.get(0).getValue())[0];
                if (logits.length == 1) return 1.0 / (1.0 + Math.exp(-logits[0]));
                double e0 = Math.exp(logits[0]), e1 = Math.exp(logits[1]);   // 2-class head: P(class 1)
                return e1 / (e0 + e1);
            }
        } catch (OrtException e) {
            throw new IllegalStateException("ONNX cross-encoder failed", e);
        }
    }

    @Override public double defaultThreshold() { return 0.80; }
    @Override public String name() { return "onnx-cross-encoder"; }
}
