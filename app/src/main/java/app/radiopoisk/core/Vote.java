package app.radiopoisk.core;

import java.util.ArrayList;
import java.util.List;

/** Несколько замеров подряд: верим тому, что повторилось. */
public final class Vote {
    private final List<Analyzer.Result> all = new ArrayList<>();

    public void add(Analyzer.Result r) { all.add(r); if (all.size() > 400) all.remove(0); }
    public int size() { return all.size(); }

    static boolean same(Analyzer.Result a, Analyzer.Result b) {
        if (a.kind != b.kind) return false;
        boolean fsk = a.kind == Analyzer.Kind.FSK2 || a.kind == Analyzer.Kind.FSK4;
        return !fsk || Math.abs(a.baud - b.baud) <= a.baud * 0.01;
    }

    public int count(Analyzer.Result r) { int n = 0; for (Analyzer.Result x : all) if (same(x, r)) n++; return n; }

    /** Число замеров, когда в эфире что-то было. */
    public int active() { int n = 0; for (Analyzer.Result r : all) if (r.kind != Analyzer.Kind.SILENT) n++; return n; }

    public Analyzer.Result best() {
        Analyzer.Result b = null;
        int bn = 0;
        for (Analyzer.Result r : all) {
            if (r.kind == Analyzer.Kind.SILENT) continue;
            int n = count(r);
            boolean fsk = r.kind == Analyzer.Kind.FSK2 || r.kind == Analyzer.Kind.FSK4;
            // Цифровую модуляцию с нестандартной скоростью один замер не доказывает
            if (fsk && n < 2 && !Analyzer.standard(r.baud)) continue;
            if (fsk && n * 3 < active()) continue;
            if (n > bn || n == bn && r.bits.length() > b.bits.length()) { b = r; bn = n; }
        }
        if (b != null) return b;
        Analyzer.Result r = new Analyzer.Result();
        r.kind = active() > 0 ? Analyzer.Kind.OTHER : Analyzer.Kind.SILENT;
        return r;
    }
}
