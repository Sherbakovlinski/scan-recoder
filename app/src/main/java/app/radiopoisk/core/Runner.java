package app.radiopoisk.core;

/** Общий вид рабочего потока для любого приёмника. */
public abstract class Runner implements Runnable {
    public volatile boolean stop;

    public abstract void scan(Band b);
    public abstract void tune(double hz, Demod.Mode m);
    public abstract void tuneAuto(double hz, double bw);
    public abstract void measure();
    public abstract void restart();
    public abstract void close();
    /** Есть звук, расшифровка, запись и проверка на микрофон. */
    public abstract boolean listens();
    public void startTest() { }
    public void record(java.io.OutputStream to) { }
    public void stopRecord() { }
}
