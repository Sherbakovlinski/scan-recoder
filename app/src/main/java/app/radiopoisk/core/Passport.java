package app.radiopoisk.core;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Сводка по одной частоте: что измерено, на что похоже, насколько этому верить. */
public final class Passport {
    private final double freq;
    public final Vote vote = new Vote();
    public final Timeline time = new Timeline();
    private final Map<String, Integer> protocols = new LinkedHashMap<>();
    private Frame main;
    private boolean solid;
    private int combs, windows, present;
    private double spacing, width;
    private int lines;
    public boolean overload;
    public double offset;
    public float snr, level;
    private double video;

    private int miss;

    /** Картинка меняется, поэтому отдельный пропуск признака ещё ничего не значит. */
    public void video(double line) {
        if (line > 0) { video = line; miss = 0; } else if (++miss >= 4) video = 0;
    }

    public Passport(double freq) { this.freq = freq; }

    public void frame(Frame f) {
        if (f.stream) return;
        if (Signal.solid(f.title, f.category)) solid = true;
        protocols.merge(f.title, 1, Integer::sum);
        if (main == null || protocols.get(f.title) >= protocols.get(main.title)) main = f;
    }

    public void window(Analyzer.Result r, boolean seen, double bw, Lines l) {
        windows++;
        time.analyze();
        vote.add(r);
        if (seen) present++;
        if (bw > 0) width = width == 0 ? bw : width + 0.3 * (bw - width);
        lines = l.count;
        if (l.spacing > 0) { combs++; spacing = spacing == 0 ? l.spacing : spacing + 0.3 * (l.spacing - spacing); }
    }

    /** Те же выводы в виде записи списка. */
    public Signal signal() {
        Signal s = new Signal();
        s.freq = freq;
        s.bw = width;
        Analyzer.Result r = result();
        s.kind = r.kind;
        s.mod = r.mod();
        s.code = r.code();
        s.spacing = r.kind == Analyzer.Kind.COMB ? spacing : 0;
        if (main != null && video == 0 && (solid || r.kind != Analyzer.Kind.COMB)) s.take(main);
        return s;
    }

    public Analyzer.Result result() {
        if (video > 0) {
            Analyzer.Result r = new Analyzer.Result();
            r.kind = Analyzer.Kind.VIDEO;
            r.tone = video;
            return r;
        }
        // Повторяющиеся пакеты тоже дают ровные линии, поэтому помехой считаем только непрерывный сигнал
        if (combs * 2 > windows && !solid && time.steady) {
            Analyzer.Result r = new Analyzer.Result();
            r.kind = Analyzer.Kind.COMB;
            r.tone = spacing;
            return r;
        }
        return vote.best();
    }

    public Frame report() {
        time.analyze();
        Signal s = signal();
        Analyzer.Result r = result();
        boolean on = present > 0;
        Frame f = new Frame(s.type());
        f.field("блок", s.group().title + " / " + s.sub());
        f.field("уверенность", s.confidence());
        f.field("почему", s.why());
        f.field("характер", time.character(on));
        String m = s.mod;
        if (r.kind != Analyzer.Kind.COMB && r.kind != Analyzer.Kind.VIDEO && r.kind != Analyzer.Kind.SILENT && vote.active() > 1 && main == null)
            m += String.format(Locale.US, " (%d из %d замеров)", vote.count(r), vote.active());
        f.field("модуляция", m).field("кодировка", s.code);
        String sp = String.format(Locale.US, "ширина %.1f кГц", width / 1000);
        if (spacing > 0 && combs * 2 > windows) sp += String.format(Locale.US, ", линий %d через %.1f кГц", lines, spacing / 1000);
        else if (r.kind == Analyzer.Kind.FSK2) sp += String.format(Locale.US, ", две частоты ±%.1f кГц", r.dev / 1000);
        else if (r.kind == Analyzer.Kind.FSK4) sp += ", четыре частоты";
        else if (r.kind == Analyzer.Kind.CARRIER) sp += ", одна несущая";
        f.field("спектр", sp);
        if (on) f.field("смещение", String.format(Locale.US, "%+.1f кГц", offset / 1000)).field("над шумом", String.format(Locale.US, "%.0f дБ", snr));
        f.field("уровень", String.format(Locale.US, "%.1f дБ", level));
        f.field("повторяемость", time.repeat());
        if (time.levelsDiffer) f.field("передатчики", "уровни посылок заметно разные, возможно их несколько");
        if (!protocols.isEmpty()) {
            StringBuilder b = new StringBuilder();
            for (Map.Entry<String, Integer> e : protocols.entrySet()) b.append(b.length() > 0 ? "; " : "").append(e.getKey()).append(" ×").append(e.getValue());
            f.field("расшифровано", b);
        }
        String tip = tip(r, on);
        if (!tip.isEmpty()) f.field("что сделать", tip);
        return f;
    }

    private String tip(Analyzer.Result r, boolean on) {
        if (overload) return "приёмник перегружен, уменьшите усиление и повторите";
        if (r.kind == Analyzer.Kind.COMB) return "отнесите антенну от телефона, подключите донгл через экранированный удлинитель USB; если линии ослабнут, это наводка";
        if (r.kind == Analyzer.Kind.VIDEO) return "включите «Близость»: рост уровня значит, что источник приближается";
        if (!on) return "дождитесь передачи или измеряйте дольше";
        if (r.kind == Analyzer.Kind.CARRIER) return "говорите рядом и смотрите, появится ли модуляция; или нажмите «Слышит ли он комнату?»";
        if (r.kind == Analyzer.Kind.OTHER) return "запишите IQ: по записи можно разобрать сигнал подробнее";
        return "";
    }
}
