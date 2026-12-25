package app.radiopoisk.core;

public final class Band {
    public final String name;
    public final long[] ranges; // пары от-до, Гц

    public Band(String name, double... mhz) {
        this.name = name;
        ranges = new long[mhz.length];
        for (int i = 0; i < mhz.length; i++) ranges[i] = Math.round(mhz[i] * 1e6);
    }

    public static final Band[] PRESETS = {
        new Band("Жучки: частые диапазоны", 64, 174, 300, 320, 384, 470, 860, 930),
        new Band("Рации: 136–174 и 400–470", 136, 174, 400, 470),
        new Band("Рации: Си-Би 27 МГц", 26.5, 28),
        new Band("Брелоки и датчики: 315, 433, 868", 314, 316, 433, 435, 863, 870),
        new Band("FM-жучки: 64–108", 64, 108),
        new Band("Авиация: 118–137", 118, 137),
        new Band("Видеопередатчики: 1080–1300", 1080, 1300),
        new Band("Сотовые телефоны (передача): 832–862, 880–915", 832, 862, 880, 915),
        new Band("Весь диапазон: 24–1700", 24, 1700),
    };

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
        if (f >= 1080 && f < 1300 && k > 1000) return "возможен видеопередатчик";
        if (f >= 1559 && f < 1610) return "спутниковая навигация или помеха ей";
        return k > 60 ? "широкий сигнал, тип неизвестен" : "узкий сигнал, тип неизвестен";
    }

    public static Demod.Mode suggestMode(double hz, double bw) {
        double f = hz / 1e6;
        if (f >= 118 && f < 137) return Demod.Mode.AM;
        return bw > 45e3 ? Demod.Mode.WFM : Demod.Mode.NFM;
    }
}
