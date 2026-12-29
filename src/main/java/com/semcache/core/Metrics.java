package com.semcache.core;

import java.util.concurrent.atomic.LongAdder;

public final class Metrics {
    public final LongAdder requests = new LongAdder();
    public final LongAdder passthrough = new LongAdder();
    public final LongAdder hitsExact = new LongAdder();
    public final LongAdder hitsEmbedding = new LongAdder();
    public final LongAdder hitsCross = new LongAdder();
    public final LongAdder misses = new LongAdder();
    public final LongAdder upstreamErrors = new LongAdder();
    public final LongAdder shadowChecks = new LongAdder();
    public final LongAdder shadowMismatches = new LongAdder();
    public final LongAdder nearMissLabels = new LongAdder();
    public final LongAdder charsSaved = new LongAdder();
    /** Website-chatbot questions answered with "no relevant data" and no LLM call. */
    public final LongAdder noContext = new LongAdder();
    /** One-time characters spent generating example questions at upload (shown separately from ongoing savings). */
    public final LongAdder setupChars = new LongAdder();
    public final LongAdder ragPromptChars = new LongAdder();
    public final LongAdder ragPromptCount = new LongAdder();
    /** Request+response chars that cache hits avoided sending to / receiving from the LLM. */
    public final LongAdder savedChars = new LongAdder();
    /** Request+response chars actually spent on cache misses. */
    public final LongAdder missChars = new LongAdder();
    /** Request+response chars spent on background verification calls (the cache's own overhead). */
    public final LongAdder shadowChars = new LongAdder();
    public final LongAdder hitNanos = new LongAdder();
    public final LongAdder missNanos = new LongAdder();
}
