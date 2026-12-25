package app.radiopoisk.core;

public final class Band {
    public final String name;
    public final long[] ranges; // пары от-до, Гц

    public Band(String name, double... mhz) {
        this.name = name;
        ranges = new long[mhz.length];
        for (int i = 0; i < mhz.length; i++) ranges[i] = Math.round(mhz[i] * 1e6);
    }

    /** Проверять ли признаки дронов на каждом участке. */
    public boolean drones;

    private static Band drones(String name, double... mhz) { Band b = new Band(name, mhz); b.drones = true; return b; }

    private static final Band[] PRESETS = {
        new Band("Жучки: частые диапазоны", 64, 174, 300, 320, 384, 470, 860, 930),
        drones("FPV-дроны: видео и управление", 430, 440, 863, 870, 902, 928, 1080, 1360),
        drones("FPV-дроны: шире, 400–1000 и видео", 400, 1000, 1080, 1360),
        drones("FPV-видео 1080–1360", 1080, 1360),
        new Band("Рации: 136–174 и 400–470", 136, 174, 400, 470),
        new Band("Рации: Си-Би 27 МГц", 26.5, 28),
        new Band("Брелоки и датчики: 315, 433, 868", 314, 316, 433, 435, 863, 870),
        new Band("FM-жучки: 64–108", 64, 108),
        new Band("Авиация: 118–137", 118, 137),
        new Band("Сотовые телефоны (передача): 832–862, 880–915", 832, 862, 880, 915),
        new Band("Wi-Fi, Bluetooth, управление 2,4 ГГц", 2400, 2483.5),
        new Band("FPV-видео 5,8 ГГц: 5640–5950", 5640, 5950),
    };

    /** Наборы, доступные прибору; первый охватывает его целиком. */
    public static java.util.List<Band> forRadio(Radio r) {
        java.util.List<Band> l = new java.util.ArrayList<>();
        l.add(new Band("Весь диапазон прибора: " + r.span(), r.lo / 1e6, r.hi / 1e6));
        for (Band b : PRESETS) {
            java.util.List<Double> keep = new java.util.ArrayList<>();
            for (int i = 0; i < b.ranges.length; i += 2) {
                double lo = Math.max(b.ranges[i], r.lo), hi = Math.min(b.ranges[i + 1], r.hi);
                if (hi - lo >= 0.5e6) { keep.add(lo / 1e6); keep.add(hi / 1e6); }
            }
            if (keep.isEmpty()) continue;
            double[] m = new double[keep.size()];
            for (int i = 0; i < m.length; i++) m[i] = keep.get(i);
            boolean whole = m.length == b.ranges.length && m[0] * 1e6 >= b.ranges[0] - 1 && Math.abs(m[m.length - 1] * 1e6 - b.ranges[m.length - 1]) < 1;
            Band c = new Band(b.name + (whole ? "" : " (частично)"), m);
            c.drones = b.drones;
            l.add(c);
        }
        return l;
    }

    private static final Object[][] NAMES = {
        {26.5, 28.0, "Си-Би"}, {28.0, 29.7, "любительский 10 м"}, {30.0, 50.0, "нижний УКВ"}, {50.0, 64.0, "УКВ 6 м"},
        {64.0, 74.0, "УКВ-вещание"}, {87.5, 108.0, "FM-вещание"}, {108.0, 118.0, "авианавигация"}, {118.0, 137.0, "авиасвязь"},
        {137.0, 144.0, "УКВ, спутники и службы"}, {144.0, 146.0, "любительский 2 м"}, {146.0, 156.0, "УКВ, рации служб"},
        {156.0, 162.05, "морской и служебный УКВ"}, {162.05, 174.0, "УКВ, рации служб"}, {174.0, 230.0, "ТВ, ТВ-каналы 6–12"},
        {314.0, 316.0, "брелоки 315"}, {380.0, 400.0, "экстренные службы, TETRA"}, {400.0, 430.0, "ДМВ, рации служб"},
        {433.05, 434.8, "ISM 433, без лицензии"}, {430.0, 440.0, "любительский 70 см"}, {446.0, 446.2, "PMR446, без лицензии"},
        {440.0, 470.0, "ДМВ, рации служб"}, {470.0, 694.0, "цифровое ТВ и радиомикрофоны"}, {791.0, 821.0, "LTE 800, вышка"},
        {832.0, 862.0, "LTE 800, телефон"}, {863.0, 870.0, "ISM 868, без лицензии"}, {880.0, 915.0, "GSM/UMTS 900, телефон"},
        {925.0, 960.0, "GSM/UMTS 900, вышка"}, {960.0, 1215.0, "авианавигация"}, {1215.0, 1300.0, "радары, навигация, любители"},
        {1300.0, 1360.0, "радары, FPV-видео"}, {2400.0, 2483.5, "ISM 2,4 ГГц: Wi-Fi, Bluetooth, пульты"}, {5150.0, 5875.0, "5 ГГц: Wi-Fi, FPV-видео"},
        {1525.0, 1559.0, "спутниковая связь"}, {1559.0, 1610.0, "спутниковая навигация"},
    };

    /** Название участка эфира. */
    public static String range(double hz) {
        double f = hz / 1e6;
        for (Object[] n : NAMES) if (f >= (Double) n[0] && f < (Double) n[1]) return (String) n[2];
        return f < 30 ? "короткие волны" : f < 300 ? "УКВ" : f < 3000 ? "ДМВ" : "сантиметровые волны";
    }

    /** Осторожное предположение по частоте и ширине. Только подсказка. */
    public static String guess(double hz, double bw) {
        double f = hz / 1e6;
        double k = bw / 1e3;
        if (Math.abs(f / 28.8 - Math.rint(f / 28.8)) * 28.8 < 0.006 && k < 12) return "помеха самого донгла";
        if (f >= 26.5 && f < 28) return "рация Си-Би";
        if (f >= 87.5 && f <= 108) return k > 60 ? "FM-радио или FM-жучок" : "узкий сигнал в FM-диапазоне";
        if (f >= 64 && f < 87.5) return k > 60 ? "широкая FM, возможен жучок" : "узкий передатчик";
        if (f >= 108 && f < 118) return "авианавигация или жучок";
        if (f >= 118 && f < 137) return "авиасвязь (AM)";
        if (f >= 144 && f < 146) return "любительская связь";
        if (f >= 137 && f < 174) return k > 40 ? "широкая FM, возможен жучок" : "рация УКВ";
        if (f >= 174 && f < 230 || f >= 470 && f < 694) return k > 1000 ? "цифровое ТВ" : "радиомикрофон или жучок";
        if (f >= 314 && f < 316) return "брелок или датчик 315";
        if (f >= 433.05 && f < 434.8) return k > 60 ? "широкая FM на 433, возможен жучок" : "датчик, брелок или рация LPD";
        if (f >= 446 && f < 446.2) return "рация PMR446";
        if (f >= 380 && f < 400) return k > 15 ? "похоже на TETRA (шифрованная связь)" : "служебная связь";
        if (f >= 400 && f < 470) return k > 60 ? "широкая FM, возможен жучок" : "рация ДМВ";
        if (f >= 791 && f < 821) return "вышка LTE 800";
        if (f >= 832 && f < 862) return "телефон или GSM/LTE-жучок передаёт";
        if (f >= 863 && f < 870) return "датчик, сигнализация или радиомикрофон 868";
        if (f >= 880 && f < 915) return "телефон или GSM-жучок передаёт";
        if (f >= 925 && f < 960) return "вышка GSM/UMTS 900";
        if (f >= 1089 && f < 1091) return "ответчики самолётов";
        if (f >= 1080 && f < 1360 && k > 5000) return "широкий сигнал, возможно FPV-видео 1,2–1,3 ГГц";
        if (f >= 960 && f < 1215) return "авианавигация (DME, ответчики)";
        if (f >= 2400 && f < 2484) return "Wi-Fi, Bluetooth или пульт дрона";
        if (f >= 5150 && f < 5950) return "Wi-Fi 5 ГГц или FPV-видео";
        if (f >= 1559 && f < 1610) return "спутниковая навигация или помеха ей";
        return k > 60 ? "широкий сигнал, тип неизвестен" : "узкий сигнал, тип неизвестен";
    }

    public static Demod.Mode suggestMode(double hz, double bw) {
        double f = hz / 1e6;
        if (f >= 118 && f < 137) return Demod.Mode.AM;
        return bw > 30e3 || f >= 64 && f <= 108 ? Demod.Mode.WFM : Demod.Mode.NFM;
    }
}
