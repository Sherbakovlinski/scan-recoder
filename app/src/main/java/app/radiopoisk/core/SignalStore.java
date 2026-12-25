package app.radiopoisk.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Список найденных сигналов и запомненный фон. */
public final class SignalStore {
    private final List<Signal> all = new ArrayList<>();
    private int nextId = 1;
    private boolean hasBaseline;

    public synchronized void add(Detector.Hit h, long now) {
        Signal best = null;
        double bestD = 1e18;
        for (Signal s : all) {
            double d = Math.abs(s.freq - h.freq);
            boolean bothWide = s.bw > 1e6 && h.bw > 1e6;
            if (!bothWide && Math.max(s.bw, h.bw) > 1e6) continue;
            double tol = Math.max(6e3, Math.max(s.bw, h.bw) * 0.5);
            if (d < tol && d < bestD) { best = s; bestD = d; }
        }
        if (best == null) {
            best = new Signal();
            best.id = nextId++;
            best.freq = h.freq;
            best.bw = h.bw;
            best.firstSeen = now;
            best.power = h.power;
            best.maxPower = h.power;
            all.add(best);
        } else {
            best.freq += 0.3 * (h.freq - best.freq);
            best.bw = Math.max(h.bw, best.bw * 0.9);
            best.power = h.power;
            best.maxPower = Math.max(best.maxPower, h.power);
        }
        best.snr = h.snr;
        best.lastSeen = now;
        best.hits++;
        best.spur = "помеха самого донгла".equals(best.type());
    }

    public synchronized List<Signal> snapshot() {
        List<Signal> r = new ArrayList<>();
        for (Signal s : all) r.add(s.copy());
        final boolean base = hasBaseline;
        Collections.sort(r, (a, b) -> {
            int ra = rank(a, base), rb = rank(b, base);
            return ra != rb ? ra - rb : Float.compare(b.power, a.power);
        });
        return r;
    }

    private static int rank(Signal s, boolean base) {
        if (s.spur) return 3;
        if (!base) return 1;
        return !s.known ? 0 : s.louder() ? 1 : 2;
    }

    public synchronized boolean hasBaseline() { return hasBaseline; }

    /** Всё, что найдено до этого момента, становится фоном. */
    public synchronized int learn() {
        for (Signal s : all) { s.known = true; s.basePower = s.maxPower; }
        hasBaseline = true;
        return all.size();
    }

    /** Убирает найденное, фон остаётся. */
    public synchronized void clearFound() {
        for (int i = all.size() - 1; i >= 0; i--) if (!all.get(i).known) all.remove(i);
    }

    public synchronized void clearAll() { all.clear(); hasBaseline = false; }

    public synchronized String save() {
        StringBuilder b = new StringBuilder();
        for (Signal s : all) if (s.known)
            b.append(String.format(Locale.US, "%.0f;%.0f;%.1f%n", s.freq, s.bw, s.basePower));
        return b.toString();
    }

    public synchronized void load(String text) {
        for (String line : text.split("\\R")) {
            String[] p = line.split(";");
            if (p.length != 3) continue;
            try {
                Signal s = new Signal();
                s.freq = Double.parseDouble(p[0]);
                s.bw = Double.parseDouble(p[1]);
                s.basePower = s.power = s.maxPower = Float.parseFloat(p[2]);
                s.known = true;
                s.id = nextId++;
                s.spur = "помеха самого донгла".equals(s.type());
                all.add(s);
                hasBaseline = true;
            } catch (NumberFormatException ignored) { }
        }
    }
}
