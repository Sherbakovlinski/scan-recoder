package app.radiopoisk.core;

public final class Signal {
    public int id;
    public double freq, bw;
    public float snr, power, maxPower;
    public long firstSeen, lastSeen;
    public int hits;
    /** Был в эфире, когда запоминали фон. */
    public boolean known;
    public float basePower = -200;
    public boolean spur;

    /** Итог проверки после прохода. */
    public Analyzer.Kind kind;
    public String mod = "", code = "", proto = "";
    public Group decoded;
    public int tries;
    /** Шаг гребёнки, Гц. */
    public double spacing;

    public Signal copy() {
        Signal s = new Signal();
        s.id = id; s.freq = freq; s.bw = bw; s.snr = snr; s.power = power; s.maxPower = maxPower;
        s.firstSeen = firstSeen; s.lastSeen = lastSeen; s.hits = hits; s.known = known;
        s.basePower = basePower; s.spur = spur;
        s.kind = kind; s.mod = mod; s.code = code; s.proto = proto; s.decoded = decoded; s.tries = tries; s.spacing = spacing;
        return s;
    }

    /** Знакомый сигнал стал заметно сильнее, чем в фоне. */
    public boolean louder() { return known && power > basePower + 12; }

    private boolean heard() { return kind != null && kind != Analyzer.Kind.SILENT && kind != Analyzer.Kind.BURSTS; }

    /** К чему относится: сначала по содержимому, если его удалось разобрать, иначе по частоте и ширине. */
    public String type() {
        if (!proto.isEmpty()) return proto;
        if (kind == Analyzer.Kind.COMB) return String.format(java.util.Locale.US, "помеха электроники, линии через %.1f кГц", spacing / 1000);
        double f = freq / 1e6;
        if (kind == Analyzer.Kind.VIDEO) return "аналоговая видеокамера: FPV-дрон или беспроводная камера";
        if (kind == Analyzer.Kind.HOP) return "скачущий линк, похоже на управление дроном";
        boolean fm = f >= 87.5 && f <= 108;
        if (kind == Analyzer.Kind.FM_STEREO) return fm ? "FM-радиостанция" : "стереопередатчик вне FM-диапазона";
        if (!spur && (kind == Analyzer.Kind.FM_SOUND || kind == Analyzer.Kind.FM_TONE) && (fm || bw > 45e3))
            return fm ? "FM без стереосигнала: моностанция, слабая станция или жучок" : "широкая ЧМ со звуком, похоже на радиомикрофон или жучок";
        if (kind == Analyzer.Kind.CARRIER && !spur) return "ровная несущая: помеха электроники или молчащий передатчик";
        if (kind == Analyzer.Kind.FSK4) return "вероятно, цифровая рация";
        if (kind == Analyzer.Kind.FSK2) return "цифровая передача, протокол не опознан";
        return Band.guess(freq, bw);
    }

    public Group group() {
        double f = freq / 1e6;
        if (spur || kind == Analyzer.Kind.COMB && proto.isEmpty()) return Group.SPUR;
        if (kind == Analyzer.Kind.VIDEO || kind == Analyzer.Kind.HOP) return Group.DRONE;
        boolean ism = f >= 314 && f < 316 || f >= 433.05 && f < 434.8 || f >= 863 && f < 870;
        if (decoded == Group.DATA && ism) return Group.REMOTE;
        if (decoded != null) return decoded;
        if (f >= 791 && f < 821 || f >= 832 && f < 862 || f >= 880 && f < 960) return Group.CELL;
        if (f >= 87.5 && f <= 108 && (kind == Analyzer.Kind.FM_STEREO || !heard())) return Group.BROADCAST;
        if ((f >= 174 && f < 230 || f >= 470 && f < 694) && bw > 1e6) return Group.BROADCAST;
        if (f >= 1080 && f < 1360 && bw > 5e6 || f >= 5640 && f < 5950 && bw > 5e6) return Group.DRONE;
        boolean sound = kind == Analyzer.Kind.FM_SOUND || kind == Analyzer.Kind.FM_TONE || kind == Analyzer.Kind.FM_STEREO;
        boolean fmBand = f >= 64 && f <= 108;
        if (fmBand && (sound || kind == Analyzer.Kind.CARRIER) || sound && bw > 45e3) return Group.CHECK;
        if (f >= 108 && f < 137 || f >= 1089 && f < 1091) return Group.AIR;
        if (kind == Analyzer.Kind.FSK4) return Group.VOICE;
        if (ism && !sound && kind != Analyzer.Kind.CARRIER) return Group.REMOTE;
        if (kind == Analyzer.Kind.FSK2) return Group.DATA;
        if (kind == Analyzer.Kind.CARRIER || kind == Analyzer.Kind.OTHER) return Group.UNKNOWN;
        if (sound) return Group.VOICE;
        if (f >= 26.5 && f < 28 || f >= 137 && f < 174 || f >= 380 && f < 470) return Group.VOICE;
        return Group.UNKNOWN;
    }

    void take(Frame f) {
        proto = f.title;
        decoded = f.category;
        if (!f.mod.isEmpty()) mod = f.mod;
        if (!f.code.isEmpty()) code = f.code;
    }

    /** Подкатегория внутри блока. */
    public String sub() {
        double f = freq / 1e6;
        switch (group()) {
            case CHECK:
                if (f >= 64 && f <= 108) return "FM-диапазон 64–108";
                return "Широкая ЧМ вне вещания";
            case DRONE: return kind == Analyzer.Kind.VIDEO ? "Видео с камеры" : kind == Analyzer.Kind.HOP ? "Линк управления" : "Широкий сигнал в полосе FPV";
            case VOICE:
                if (proto.startsWith("Цифровая рация")) return "Цифровые: " + proto.substring(15);
                if (kind == Analyzer.Kind.FSK4) return "Цифровые, тип не опознан";
                if (f < 28) return "Си-Би 27 МГц";
                if (f >= 144 && f < 146 || f >= 430 && f < 433.05 || f >= 434.8 && f < 440) return "Любительские";
                if (f >= 433.05 && f < 434.8) return "LPD433";
                if (f >= 446 && f < 446.2) return "PMR446";
                if (f >= 380 && f < 400) return "TETRA и экстренные службы";
                if (f >= 156 && f < 162.05) return "Морские и служебные УКВ";
                return f < 300 ? "Служебные УКВ 137–174" : "Служебные ДМВ 400–470";
            case REMOTE:
                if (proto.startsWith("Датчик погоды")) return "Датчики погоды";
                if (proto.startsWith("Пульт")) return "Пульты и брелоки";
                return f < 400 ? "Устройства 315 МГц" : f < 500 ? "Устройства 433 МГц" : "Устройства 868 МГц";
            case DATA:
                if (proto.startsWith("Пейджер")) return "Пейджеры";
                if (proto.startsWith("Пакетная")) return "Пакетная связь и APRS";
                return kind == Analyzer.Kind.FSK2 ? "Потоки 2-FSK" : "Прочие данные";
            case AIR: return f < 118 ? "Навигация" : f < 137 ? "Голос AM" : "Ответчики самолётов";
            case BROADCAST: return f <= 108 ? "FM-станции" : "Телевидение и цифровое радио";
            case CELL: return f >= 832 && f < 862 || f >= 880 && f < 915 ? "Телефоны и модемы" : "Вышки";
            case SPUR: return kind == Analyzer.Kind.COMB ? "Наводки электроники" : "Кварц донгла";
            default: return kind == null || kind == Analyzer.Kind.SILENT ? "Ещё не проверены или молчат"
                : kind == Analyzer.Kind.CARRIER ? "Ровная несущая" : "Сложная модуляция";
        }
    }

    /** Содержимое разобрано по известному протоколу, а не просто принято как биты. */
    static boolean solid(String proto, Group g) {
        return !proto.isEmpty() && g != Group.UNKNOWN && !proto.startsWith("Цифровая посылка") && !proto.startsWith("Посылка");
    }

    public String confidence() {
        if (solid(proto, decoded)) return "высокая";
        if (kind == Analyzer.Kind.COMB) return Math.abs(spacing - 8000) < 250 ? "высокая" : "средняя";
        if (kind == Analyzer.Kind.FM_STEREO || kind == Analyzer.Kind.VIDEO) return "высокая";
        if (kind == Analyzer.Kind.HOP) return "средняя";
        return heard() && kind != Analyzer.Kind.OTHER && kind != Analyzer.Kind.CARRIER ? "средняя" : "низкая";
    }

    public String why() {
        if (!proto.isEmpty() && !solid(proto, decoded)) return "посылки принимаются, но их формат неизвестен";
        if (!proto.isEmpty()) return "содержимое разобрано по правилам протокола";
        if (group() == Group.DRONE && kind == null) return "широкий сигнал в полосе, где работает FPV-видео; Wi-Fi выглядит похоже";
        if (kind == null || kind == Analyzer.Kind.SILENT) return "сигнал молчал, судим только по частоте";
        switch (kind) {
            case COMB: return "много ровных линий через " + String.format(java.util.Locale.US, "%.1f", spacing / 1000) + " кГц, " + Lines.cause(spacing);
            case FM_STEREO: return "есть пилот-тон 19 кГц, его передают вещательные станции";
            case VIDEO: return "мощность меняется в такт строкам телевизионной картинки";
            case HOP: return "много коротких посылок на разных каналах; так же работают некоторые датчики и счётчики";
            case CARRIER: return "передатчик включён, но звука и данных нет";
            case FSK2: case FSK4: return "уровни и скорость символов устойчивы, но протокол неизвестен";
            case FM_SOUND: case FM_TONE: case AM: return "вид модуляции измерен, назначение взято по частоте";
            default: return "модуляция не опознана, судим по частоте";
        }
    }

    // ---------- хранение ----------

    public String save() {
        return freq + "\t" + bw + "\t" + snr + "\t" + power + "\t" + hits + "\t" + (known ? 1 : 0) + "\t" + (spur ? 1 : 0) + "\t" + firstSeen + "\t"
            + lastSeen + "\t" + (kind == null ? "-" : kind.name()) + "\t" + (decoded == null ? "-" : decoded.name()) + "\t" + spacing + "\t" + clean(mod) + "\t" + clean(code) + "\t" + clean(proto) + "\t.";
    }

    private static String clean(String s) { return s.replace('\t', ' ').replace('\n', ' '); }

    /** null, если строка повреждена. */
    public static Signal parse(String line) {
        String[] p = line.split("\t");
        if (p.length != 16) return null;
        try {
            Signal s = new Signal();
            s.freq = Double.parseDouble(p[0]); s.bw = Double.parseDouble(p[1]);
            s.snr = Float.parseFloat(p[2]); s.power = s.maxPower = Float.parseFloat(p[3]);
            s.hits = Integer.parseInt(p[4]); s.known = p[5].equals("1"); s.spur = p[6].equals("1");
            s.firstSeen = Long.parseLong(p[7]); s.lastSeen = Long.parseLong(p[8]);
            s.kind = p[9].equals("-") ? null : Analyzer.Kind.valueOf(p[9]);
            s.decoded = p[10].equals("-") ? null : Group.valueOf(p[10]);
            s.spacing = Double.parseDouble(p[11]); s.mod = p[12]; s.code = p[13]; s.proto = p[14];
            return s;
        } catch (IllegalArgumentException e) { return null; }
    }
}
