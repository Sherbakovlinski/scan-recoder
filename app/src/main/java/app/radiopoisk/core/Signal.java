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

    public Signal copy() {
        Signal s = new Signal();
        s.id = id; s.freq = freq; s.bw = bw; s.snr = snr; s.power = power; s.maxPower = maxPower;
        s.firstSeen = firstSeen; s.lastSeen = lastSeen; s.hits = hits; s.known = known;
        s.basePower = basePower; s.spur = spur;
        return s;
    }

    /** Знакомый сигнал стал заметно сильнее, чем в фоне. */
    public boolean louder() { return known && power > basePower + 12; }

    public String type() { return Band.guess(freq, bw); }
}
