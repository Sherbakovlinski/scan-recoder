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

    public Signal copy() {
        Signal s = new Signal();
        s.id = id; s.freq = freq; s.bw = bw; s.snr = snr; s.power = power; s.maxPower = maxPower;
        s.firstSeen = firstSeen; s.lastSeen = lastSeen; s.hits = hits; s.known = known;
        s.basePower = basePower; s.spur = spur;
        s.kind = kind; s.mod = mod; s.code = code; s.proto = proto; s.decoded = decoded; s.tries = tries;
        return s;
    }

    /** Знакомый сигнал стал заметно сильнее, чем в фоне. */
    public boolean louder() { return known && power > basePower + 12; }

    private boolean heard() { return kind != null && kind != Analyzer.Kind.SILENT && kind != Analyzer.Kind.BURSTS; }

    /** К чему относится: сначала по содержимому, если его удалось разобрать, иначе по частоте и ширине. */
    public String type() {
        if (!proto.isEmpty()) return proto;
        double f = freq / 1e6;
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
        if (spur) return Group.SPUR;
        boolean ism = f >= 314 && f < 316 || f >= 433.05 && f < 434.8 || f >= 863 && f < 870;
        if (decoded == Group.DATA && ism) return Group.REMOTE;
        if (decoded != null) return decoded;
        if (f >= 791 && f < 821 || f >= 832 && f < 862 || f >= 880 && f < 960) return Group.CELL;
        if (f >= 87.5 && f <= 108 && (kind == Analyzer.Kind.FM_STEREO || !heard())) return Group.BROADCAST;
        if ((f >= 174 && f < 230 || f >= 470 && f < 694) && bw > 1e6) return Group.BROADCAST;
        if (f >= 1080 && f < 1300 && bw > 1e6) return Group.CHECK;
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
}
