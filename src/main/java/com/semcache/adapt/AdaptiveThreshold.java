package com.semcache.adapt;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Comparator;

/**
 * Drift-adaptive similarity threshold.
 *  - Keeps a sliding window of the most recent (similarity, was-correct) observations.
 *  - Fits P(correct | similarity) NON-parametrically with isotonic regression (Pool-Adjacent-Violators),
 *    so no sigmoid/logistic shape is assumed.
 *  - Picks the lowest similarity whose block has a Wilson lower-confidence-bound precision >= target.
 *  Old observations fall out of the window, so the threshold follows changing query traffic.
 */
public final class AdaptiveThreshold {
    public record Obs(double sim, boolean ok) {}
    public record Snapshot(int windowSize, double accuracy, double upper, double lower) {}

    private final ArrayDeque<Obs> window = new ArrayDeque<>();
    private final int capacity, minSamples;
    private final double target, defaultUpper, floor, ceiling, band;
    private static final double Z = 1.0;
    private volatile double upper;

    public AdaptiveThreshold(int capacity, int minSamples, double target, double defaultUpper,
                             double floor, double ceiling, double band) {
        this.capacity = capacity;
        this.minSamples = minSamples;
        this.target = target;
        this.defaultUpper = defaultUpper;
        this.floor = floor;
        this.ceiling = ceiling;
        this.band = band;
        this.upper = defaultUpper;
    }

    /** At/above this similarity a cached answer is served without the cross-encoder. */
    public double upper() { return upper; }
    /** Below this similarity the candidate is ignored. Between lower and upper the cross-encoder decides. */
    public double lower() { return Math.max(floor, upper - band); }

    public synchronized void record(double sim, boolean ok) {
        window.addLast(new Obs(sim, ok));
        while (window.size() > capacity) window.removeFirst();
        refit();
    }

    public synchronized Snapshot snapshot() {
        int ok = 0;
        for (Obs o : window) if (o.ok()) ok++;
        return new Snapshot(window.size(), window.isEmpty() ? 0 : (double) ok / window.size(), upper, lower());
    }

    private void refit() {
        int n = window.size();
        if (n < minSamples) { upper = defaultUpper; return; }
        Obs[] a = window.toArray(new Obs[0]);
        Arrays.sort(a, Comparator.comparingDouble(Obs::sim));

        // Pool Adjacent Violators -> monotone non-decreasing blocks
        double[] sum = new double[n], w = new double[n], xmin = new double[n];
        int k = 0;
        for (Obs o : a) {
            sum[k] = o.ok() ? 1 : 0;
            w[k] = 1;
            xmin[k] = o.sim();
            k++;
            while (k > 1 && sum[k - 2] / w[k - 2] >= sum[k - 1] / w[k - 1]) {
                sum[k - 2] += sum[k - 1];
                w[k - 2] += w[k - 1];
                k--;
            }
        }
        double found = ceiling;
        for (int i = 0; i < k; i++) {
            if (wilsonLower(sum[i], w[i]) >= target) { found = xmin[i]; break; }
        }
        upper = Math.min(ceiling, Math.max(floor, found));
    }

    private static double wilsonLower(double successes, double n) {
        double p = successes / n;
        double denom = 1 + Z * Z / n;
        double centre = p + Z * Z / (2 * n);
        double margin = Z * Math.sqrt(p * (1 - p) / n + Z * Z / (4 * n * n));
        return (centre - margin) / denom;
    }
}
