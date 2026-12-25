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
        best.spur = "помеха самого донгла".equals(Band.guess(best.freq, best.bw));
    }

    public synchronized List<Signal> snapshot() {
        List<Signal> r = new ArrayList<>();
        for (Signal s : all) r.add(s.copy());
        final boolean base = hasBaseline;
        Collections.sort(r, (a, b) -> {
            int ra = rank(a, base), rb = rank(b, base);
            if (ra != rb) return ra - rb;
            int c = a.sub().compareTo(b.sub());
            if (c != 0) return c;
            if (base && a.louder() != b.louder()) return a.louder() ? -1 : 1;
            return Float.compare(b.power, a.power);
        });
        return r;
    }

    /** Новые сверху, дальше по группам, внутри группы сначала те, что стали сильнее. */
    private static int rank(Signal s, boolean base) {
        if (base && !s.known && !s.spur) return 0;
        return 1 + s.group().ordinal();
    }

    /** Что ещё не проверено: слышимое недавно, не больше трёх попыток на молчащие. */
    synchronized List<Signal> unchecked(long since) {
        List<Signal> r = new ArrayList<>();
        for (Signal s : snapshot()) {
            boolean open = s.kind == null || s.kind == Analyzer.Kind.SILENT || s.kind == Analyzer.Kind.CARRIER || s.kind == Analyzer.Kind.BURSTS && s.proto.isEmpty();
            if (open && s.tries < 3 && s.lastSeen >= since) r.add(s);
        }
        return r;
    }

    /** Находка, которую определили по особому признаку, а не по пику спектра. */
    synchronized Signal special(double freq, double bw, float power, float snr, Analyzer.Result r, long now) {
        Signal s = null;
        for (Signal x : all) if (x.kind == r.kind && Math.abs(x.freq - freq) < Math.max(bw, x.bw) / 2) s = x;
        if (s == null) {
            s = new Signal();
            s.id = nextId++;
            s.firstSeen = now;
            s.maxPower = power;
            all.add(s);
        }
        s.freq = freq; s.bw = bw; s.power = power; s.snr = snr; s.lastSeen = now; s.hits++;
        s.maxPower = Math.max(s.maxPower, power);
        s.kind = r.kind; s.mod = r.mod(); s.code = r.code();
        // Куски того же широкого сигнала, найденные как отдельные пики, больше не нужны
        final Signal keep = s;
        all.removeIf(x -> x != keep && !x.known && x.proto.isEmpty() && x.lastSeen > now - 120000 && Math.abs(x.freq - freq) < bw / 2 && x.kind != Analyzer.Kind.FSK2 && x.kind != Analyzer.Kind.FSK4);
        return s.copy();
    }

    synchronized void identified(int id, Analyzer.Result a, Frame f) {
        for (Signal s : all) {
            if (s.id != id) continue;
            s.tries++;
            if (a != null && !(a.kind == Analyzer.Kind.SILENT && s.kind != null)) {
                s.kind = a.kind;
                s.mod = a.mod();
                s.code = a.code();
                s.spacing = a.kind == Analyzer.Kind.COMB ? a.tone : 0;
            }
            if (f != null) {
                s.take(f);
            }
        }
    }

    /** Уточнение после прослушивания: паспорт точнее короткой проверки. */
    synchronized void refine(Signal p) {
        if (p.kind == Analyzer.Kind.SILENT || p.kind == Analyzer.Kind.BURSTS && p.proto.isEmpty()) return;
        Signal best = null;
        for (Signal s : all) if (Math.abs(s.freq - p.freq) < Math.max(6e3, p.kind == Analyzer.Kind.VIDEO ? s.bw / 2 : 0) && (best == null || Math.abs(s.freq - p.freq) < Math.abs(best.freq - p.freq))) best = s;
        if (best == null || p.proto.isEmpty() && !best.proto.isEmpty()) return;
        best.kind = p.kind; best.mod = p.mod; best.code = p.code; best.spacing = p.spacing;
        if (!p.proto.isEmpty()) { best.proto = p.proto; best.decoded = p.decoded; }
    }

    /** Итог для человека: сколько чего нашлось. */
    public String summary() {
        int[] n = new int[Group.values().length];
        List<Signal> l = snapshot();
        int fresh = 0, total = 0;
        for (Signal s : l) {
            if (s.lastSeen == 0) continue;
            total++;
            n[s.group().ordinal()]++;
            if (hasBaseline() && !s.known && !s.spur) fresh++;
        }
        StringBuilder b = new StringBuilder("Найдено сигналов: ").append(total);
        if (hasBaseline()) b.append(", новых: ").append(fresh);
        for (Group g : Group.values()) if (n[g.ordinal()] > 0) b.append("\n").append(g.title).append(": ").append(n[g.ordinal()]);
        return b.toString();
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

    public void load(String text) { load(text, 0); }

    /** shift: поправка уровня для фона, записанного старой версией. */
    public synchronized void load(String text, float shift) {
        for (String line : text.split("\\R")) {
            String[] p = line.split(";");
            if (p.length != 3) continue;
            try {
                Signal s = new Signal();
                s.freq = Double.parseDouble(p[0]);
                s.bw = Double.parseDouble(p[1]);
                s.basePower = s.power = s.maxPower = Float.parseFloat(p[2]) + shift;
                s.known = true;
                s.id = nextId++;
                s.spur = "помеха самого донгла".equals(Band.guess(s.freq, s.bw));
                all.add(s);
                hasBaseline = true;
            } catch (NumberFormatException ignored) { }
        }
    }
}
