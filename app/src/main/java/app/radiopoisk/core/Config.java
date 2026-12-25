package app.radiopoisk.core;

import java.util.concurrent.atomic.AtomicIntegerArray;

/** Текущие значения настроек. Меняются с экрана, читаются рабочим потоком. */
public final class Config {
    private final AtomicIntegerArray v = new AtomicIntegerArray(Opt.values().length);

    public Config() { reset(); }

    public int get(Opt o) { return v.get(o.ordinal()); }
    public boolean on(Opt o) { return get(o) != 0; }
    public Config set(Opt o, int x) { v.set(o.ordinal(), x); return this; }
    public void reset() { for (Opt o : Opt.values()) set(o, o.def); }

    public static final String[] PROFILES = {"Обычный", "Поиск жучков", "Рации", "Пульты и датчики", "Чистое измерение"};
    public static final String[] PROFILE_HINTS = {
        "Все значения по умолчанию",
        "Чувствительнее, дольше стоит на каждом участке, помехи и сотовая связь скрыты",
        "Узкий канал 12,5 кГц, без пультов и пейджеров",
        "Долго стоит на участке, показывает только повторившиеся посылки",
        "Умеренное усиление без автоматики, больше замеров, канал 15 кГц",
    };

    /** Готовый набор. Поправка частоты у каждого донгла своя, её не трогаем. */
    public void profile(int p) {
        int ppm = get(Opt.PPM);
        reset();
        set(Opt.PPM, ppm);
        if (p == 1) set(Opt.THRESHOLD, 7).set(Opt.AVERAGE, 40).set(Opt.HIDE_SPUR, 1).set(Opt.HIDE_CELL, 1);
        if (p == 2) set(Opt.CHANNEL, 12500).set(Opt.PULSES, 0).set(Opt.PAGERS, 0).set(Opt.SKIP_FM, 1).set(Opt.SKIP_CELL, 1);
        if (p == 3) set(Opt.AVERAGE, 200).set(Opt.CONFIRM, 1).set(Opt.PAGERS, 0).set(Opt.DMR, 0).set(Opt.TONES, 0);
        if (p == 4) set(Opt.GAIN, 207).set(Opt.WINDOWS, 4).set(Opt.CHANNEL, 15000).set(Opt.SMOOTH, 8).set(Opt.MEASURE, 60);
    }
}
