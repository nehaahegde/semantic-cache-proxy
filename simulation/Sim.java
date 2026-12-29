import com.semcache.adapt.AdaptiveThreshold;
import java.util.Random;

/** Synthetic drift experiment: the real AdaptiveThreshold class versus two static thresholds. */
public class Sim {
    static double p(double s, boolean regimeB) {
        double shift = regimeB ? 0.10 : 0.0;
        if (s >= 0.80 + shift) return 0.99;
        if (s >= 0.70 + shift) return 0.50;
        return 0.05;
    }
    public static void main(String[] a) {
        Random rnd = new Random(42);
        AdaptiveThreshold thr = new AdaptiveThreshold(500, 30, 0.95, 0.92, 0.60, 0.99, 0.12);
        int N = 1500, drift = 700;
        System.out.println("i,sim,adaptiveT,regime,reuseAd,errAd,reuse92,err92,reuse80,err80");
        for (int i = 0; i < N; i++) {
            double s = 0.5 + 0.5 * rnd.nextDouble();
            double u = rnd.nextDouble();
            boolean b = i >= drift;
            boolean ok = u < p(s, b);
            double T = thr.upper();
            double lower = thr.lower();
            int reuseAd = s >= T ? 1 : 0, errAd = reuseAd == 1 && !ok ? 1 : 0;
            int r92 = s >= 0.92 ? 1 : 0, e92 = r92 == 1 && !ok ? 1 : 0;
            int r80 = s >= 0.80 ? 1 : 0, e80 = r80 == 1 && !ok ? 1 : 0;
            System.out.println(i + "," + s + "," + T + "," + (b ? "B" : "A") + "," + reuseAd + "," + errAd + "," + r92 + "," + e92 + "," + r80 + "," + e80);
            if (s >= lower) thr.record(s, ok);        // labels exist for near-misses and sampled hits only
        }
    }
}
