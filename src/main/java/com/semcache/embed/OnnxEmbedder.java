package com.semcache.embed;

import ai.onnxruntime.*;
import com.semcache.nlp.WordPieceTokenizer;
import com.semcache.util.Util;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Sentence embedder (e.g. all-MiniLM-L6-v2 exported to ONNX): mean pooling over last_hidden_state + L2 norm. */
public final class OnnxEmbedder implements Embedder {
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final WordPieceTokenizer tok;
    private final Set<String> inputs;

    public OnnxEmbedder(Path model, Path vocab, int maxTokens) throws Exception {
        this.tok = new WordPieceTokenizer(vocab, maxTokens);
        this.session = env.createSession(model.toString(), new OrtSession.SessionOptions());
        this.inputs = session.getInputNames();
    }

    @Override public float[] embed(String text) {
        WordPieceTokenizer.Encoded enc = tok.encode(text);
        try (OnnxTensor ids = OnnxTensor.createTensor(env, new long[][]{enc.ids()});
             OnnxTensor mask = OnnxTensor.createTensor(env, new long[][]{enc.mask()});
             OnnxTensor types = OnnxTensor.createTensor(env, new long[][]{enc.types()})) {
            Map<String, OnnxTensor> in = new HashMap<>();
            in.put("input_ids", ids);
            in.put("attention_mask", mask);
            if (inputs.contains("token_type_ids")) in.put("token_type_ids", types);
            try (OrtSession.Result r = session.run(in)) {
                float[][][] h = (float[][][]) r.get(0).getValue();   // [1, seq, hidden]
                int seq = h[0].length, dim = h[0][0].length;
                float[] pooled = new float[dim];
                for (int i = 0; i < seq; i++)
                    if (enc.mask()[i] == 1) for (int d = 0; d < dim; d++) pooled[d] += h[0][i][d];
                for (int d = 0; d < dim; d++) pooled[d] /= seq;
                return Util.l2(pooled);
            }
        } catch (OrtException e) {
            throw new IllegalStateException("ONNX embedding failed", e);
        }
    }

    @Override public String name() { return "onnx-embedder"; }
}
