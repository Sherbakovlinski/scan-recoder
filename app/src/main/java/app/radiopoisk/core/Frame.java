package app.radiopoisk.core;

import java.util.ArrayList;
import java.util.List;

/** Одна принятая посылка, разобранная по полям. */
public final class Frame {
    public interface Out { void frame(Frame f); }

    /** Что это: «Пульт EV1527», «Пейджер POCSAG». */
    public final String title;
    public String mod = "", code = "", type = "";
    public String bits = "";
    public Group category = Group.DATA;
    /** Сплошной поток без найденных границ: такие кадры в журнал идут реже. */
    public boolean stream;
    public final List<String[]> fields = new ArrayList<>();

    public Frame(String title) { this.title = title; }

    public Frame field(String name, Object value) { fields.add(new String[] {name, String.valueOf(value)}); return this; }

    /** По этому ключу отбрасываются повторы одной посылки. */
    public String key() { return title + "|" + code + "|" + (bits.isEmpty() ? fieldText() : bits); }

    private String fieldText() {
        StringBuilder b = new StringBuilder();
        for (String[] f : fields) b.append("\n  ").append(f[0]).append(": ").append(f[1]);
        return b.toString();
    }

    public String text() {
        StringBuilder b = new StringBuilder(title);
        if (!type.isEmpty()) b.append("\nТип данных: ").append(type);
        if (!mod.isEmpty()) b.append("\nМодуляция: ").append(mod);
        if (!code.isEmpty()) b.append("\nКодировка: ").append(code);
        if (!fields.isEmpty()) b.append("\nРаскадровка:").append(fieldText());
        if (!bits.isEmpty()) {
            b.append("\nHEX: ").append(Bits.hex(bits));
            b.append("\nБиты: ").append(Bits.group(bits, 256));
        }
        return b.toString();
    }
}
