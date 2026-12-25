package app.radiopoisk.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Когда передатчик включался: длительность посылок и промежутки за последние минуты. */
public final class Timeline {
    private final float[] ms = new float[180000];
    private int n, at;
    private double acc;
    private int have;

    public int packets;
    public double lengthMs, intervalMs, duty;
    public boolean steady = true, regular, levelsDiffer;

    public void feed(float[] power, int count, int rate, float offsetDb) {
        int per = rate / 1000;
        for (int i = 0; i < count; i++) {
            acc += power[i];
            if (++have == per) {
                ms[at] = Dsp.db(acc / per) + offsetDb;
                at = (at + 1) % ms.length;
                if (n < ms.length) n++;
                acc = 0;
                have = 0;
            }
        }
    }

    public double seconds() { return n / 1000.0; }

    public void analyze() {
        packets = 0;
        lengthMs = intervalMs = duty = 0;
        regular = levelsDiffer = false;
        steady = true;
        if (n < 500) return;
        float[] s = new float[n];
        for (int i = 0; i < n; i++) s[i] = ms[(at - n + i + ms.length) % ms.length];
        float[] o = s.clone();
        Arrays.sort(o);
        float lo = o[n / 10], hi = o[n - 1 - Math.max(8, n / 2000)];
        if (hi - lo < 10) return;
        steady = false;
        float thr = Math.max(lo + 6, hi - 14);
        List<int[]> ev = new ArrayList<>(); // {начало, конец}
        for (int i = 0; i < n; i++) {
            if (s[i] < thr) continue;
            if (!ev.isEmpty() && i - ev.get(ev.size() - 1)[1] <= 15) ev.get(ev.size() - 1)[1] = i;
            else ev.add(new int[] {i, i});
        }
        for (int i = ev.size() - 1; i >= 0; i--) if (ev.get(i)[1] - ev.get(i)[0] < 2) ev.remove(i);
        packets = ev.size();
        if (packets == 0) return;
        double[] len = new double[packets], lev = new double[packets];
        for (int i = 0; i < packets; i++) {
            int[] e = ev.get(i);
            len[i] = e[1] - e[0] + 1;
            duty += len[i] / n;
            for (int k = e[0]; k <= e[1]; k++) lev[i] = i == 0 && k == e[0] ? s[k] : Math.max(k == e[0] ? -200 : lev[i], s[k]);
        }
        Arrays.sort(len);
        lengthMs = len[packets / 2];
        Arrays.sort(lev);
        levelsDiffer = packets >= 4 && lev[packets * 3 / 4] - lev[packets / 4] > 8;
        if (packets < 4) return;
        double[] gap = new double[packets - 1];
        for (int i = 1; i < packets; i++) gap[i - 1] = ev.get(i)[0] - ev.get(i - 1)[0];
        Arrays.sort(gap);
        intervalMs = gap[gap.length / 2];
        int ok = 0;
        for (double g : gap) if (Math.abs(g - intervalMs) < Math.max(12, intervalMs * 0.05)) ok++;
        regular = ok >= gap.length * 0.7;
    }

    public String character(boolean present) {
        if (steady) return present ? "непрерывная" : "сигнала нет";
        if (packets == 0) return "сигнала нет";
        String s = lengthMs < 15 ? "импульсная" : duty > 0.9 ? "почти непрерывная" : "пакетная";
        return s + String.format(Locale.US, ", в эфире %.0f %% времени", Math.max(1, duty * 100));
    }

    public String repeat() {
        if (steady || packets == 0) return "отдельных посылок за " + Math.round(seconds()) + " с нет";
        String s = String.format(Locale.US, "посылок %d за %.0f с, длина около %s", packets, seconds(), time(lengthMs));
        if (packets < 4) return s + "; для интервалов мало данных";
        return s + (regular ? ", ровно каждые " : ", нерегулярно, в среднем через ") + time(intervalMs);
    }

    private static String time(double ms) {
        return ms < 1000 ? String.format(Locale.US, "%.0f мс", ms) : String.format(Locale.US, "%.1f с", ms / 1000);
    }
}
