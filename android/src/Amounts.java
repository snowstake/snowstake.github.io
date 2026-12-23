package io.github.surmofficial.snowstake;

/** The amounts of the page's table from the numbers of a forecast: the same sums as at(), between() and fell() in ski.html. Plain Java, so that it can be tried without a phone */
final class Amounts {
    static final long HOUR = 3600_000L, STEP = 6 * HOUR;

    /** Running total `a`, one value each 6 hours, at time t. `curves` says how each 6 hours' snow is spread inside it; none is evenly */
    static double at(double[] a, long start, long t, int[][] curves) {
        double i = Math.max(0, Math.min(a.length - 1, (t - start) / (double) STEP));
        int j = (int) i, k = Math.min(j + 1, a.length - 1);
        double f = i - j;
        int[] c = curves != null && j < curves.length ? curves[j] : null;
        if (c != null && f > 0) {
            double x = f * (c.length + 1);
            int n = (int) x;
            f = done(c, n) + (done(c, n + 1) - done(c, n)) * (x - n);
        }
        return a[j] + (a[k] - a[j]) * f;
    }
    private static double done(int[] c, int n) { return n < 1 ? 0 : n > c.length ? 1 : c[n - 1] / 100.0; }

    /** Inches in the next so many hours, or NaN where the forecast ends well before that */
    static double next(double[] best, long start, int[][] curves, long now, int hours) {
        long to = now + hours * HOUR;
        if (best.length == 0 || to > start + (best.length * 6L + 24) * HOUR) return Double.NaN;
        return at(best, start, to, curves) - at(best, start, now, curves);
    }

    /** Inches that fell in the last so many hours: 6-hour steps up to the start of the forecast, then the forecast up to now */
    static double last(double[] past, double[] best, long start, int[][] curves, long now, int hours) {
        if (past == null || best.length == 0) return Double.NaN;
        double[] sum = new double[past.length + 1];
        for (int i = 0; i < past.length; i++) sum[i + 1] = sum[i] + past[i];
        long from = now - hours * HOUR;
        return sum[past.length] - at(sum, start - past.length * STEP, Math.min(from, start), null)
            + at(best, start, now, curves) - at(best, start, Math.max(from, start), curves);
    }

    static String text(double inches, boolean cm) {
        if (Double.isNaN(inches)) return "\u2013";
        double v = inches * (cm ? 2.54 : 1);
        return (inches < .1 ? "0" : v < 1 ? "<1" : String.valueOf(Math.round(v))) + (cm ? "" : "\"");
    }
}
