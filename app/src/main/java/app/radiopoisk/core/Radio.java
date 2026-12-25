package app.radiopoisk.core;

/** Чем принимаем. От прибора зависят границы диапазона и то, есть ли звук и расшифровка. */
public enum Radio {
    RTL("RTL-SDR (R820T/R828D, Blog V3/V4)", "Поиск, звук и расшифровка. Нужен драйвер «SDR driver»", Link.DRIVER, 24, 1766),
    E4000("RTL-SDR с тюнером E4000", "Есть провал примерно на 1100–1250 МГц", Link.DRIVER, 52, 2200),
    HACKRF("HackRF One", "Через «SDR driver». Протокол драйвера не умеет выше 4,2 ГГц. Не проверено", Link.DRIVER, 1, 4200),
    SDRPLAY("SDRplay RSP", "Нужен драйвер SDRplay для Android, работают не все настройки. Не проверено", Link.DRIVER, 1, 2000),
    NETWORK("Удалённый приёмник rtl_tcp", "Донгл на компьютере или Raspberry Pi в той же сети", Link.NETWORK, 24, 1766),
    TINYSA_LOW("tinySA, вход LOW", "Только уровни: поиск и близость, без звука и расшифровки", Link.TINYSA, 0.1, 350),
    TINYSA_HIGH("tinySA, вход HIGH", "Только уровни: поиск и близость, без звука и расшифровки", Link.TINYSA, 240, 960),
    TINYSA_ULTRA("tinySA Ultra, до 800 МГц", "Только уровни. Обычный режим, самый точный", Link.TINYSA, 0.1, 800),
    TINYSA_ULTRA6("tinySA Ultra, режим Ultra до 6 ГГц", "Только уровни. Режим Ultra сначала включите на самом приборе; выше 5,3 ГГц точность хуже", Link.TINYSA, 0.1, 6000);

    public enum Link { DRIVER, NETWORK, TINYSA }

    public final String title, hint;
    public final Link link;
    public final double lo, hi; // Гц

    Radio(String title, String hint, Link link, double lo, double hi) {
        this.title = title; this.hint = hint; this.link = link; this.lo = lo * 1e6; this.hi = hi * 1e6;
    }

    /** Отдаёт сам сигнал, а не только уровни. */
    public boolean listens() { return link != Link.TINYSA; }

    public boolean covers(double hz) { return hz >= lo && hz <= hi; }

    public String span() { return mhz(lo) + "–" + mhz(hi) + " МГц"; }

    private static String mhz(double hz) { double m = hz / 1e6; return m == Math.rint(m) ? String.valueOf((long) m) : String.valueOf(m).replace('.', ','); }
}
