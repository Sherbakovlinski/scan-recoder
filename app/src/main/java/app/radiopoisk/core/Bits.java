package app.radiopoisk.core;

import java.util.Locale;

/** Разбор битовой строки: преамбула, синхрослово, данные, контрольная сумма. */
public final class Bits {
    private Bits() {}

    private static final String[][] SYNCS = {
        {"01010100001111010101010000111101", "543D 543D, счётчики wireless M-Bus"},
        {"0010110111010100", "2DD4, модули HopeRF/Silicon Labs"},
        {"11010011100100011101001110010001", "D391 D391, чипы TI CC11xx"},
        {"1101001110010001", "D391, чипы TI CC11xx"},
        {"1001001111010011", "93D3, чипы TI CC11xx"},
        {"01111100110100100001010111011000", "7CD215D8, пейджинг POCSAG"},
    };

    public static String hex(String bits) {
        StringBuilder h = new StringBuilder();
        for (int i = 0; i < bits.length() && i < 1024; i += 4) {
            int v = 0;
            for (int j = 0; j < 4; j++) v = v * 2 + (i + j < bits.length() && bits.charAt(i + j) == '1' ? 1 : 0);
            h.append(Character.toUpperCase(Character.forDigit(v, 16)));
            if (i % 8 == 4) h.append(' ');
        }
        return h.toString().trim();
    }

    public static String group(String bits, int max) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < bits.length() && i < max; i++) {
            if (i > 0 && i % 4 == 0) b.append(' ');
            b.append(bits.charAt(i));
        }
        if (bits.length() > max) b.append(" … всего ").append(bits.length());
        return b.toString();
    }

    public static byte[] bytes(String bits) {
        byte[] r = new byte[bits.length() / 8];
        for (int i = 0; i < r.length; i++) r[i] = (byte) Integer.parseInt(bits.substring(i * 8, i * 8 + 8), 2);
        return r;
    }

    /** Текст, если он там действительно есть, иначе null. */
    public static String ascii(byte[] b) {
        StringBuilder all = new StringBuilder(), run = new StringBuilder(), best = new StringBuilder();
        int good = 0;
        for (byte x : b) {
            boolean p = x >= 32 && x < 127;
            all.append(p ? (char) x : '·');
            if (p) { good++; run.append((char) x); if (run.length() > best.length()) best = new StringBuilder(run); } else run.setLength(0);
        }
        return best.length() >= 6 || b.length >= 5 && good >= b.length * 0.85 ? all.toString() : null;
    }

    static int crc16(byte[] b, int from, int n, int poly, int init) {
        int c = init;
        for (int i = from; i < from + n; i++) {
            c ^= (b[i] & 255) << 8;
            for (int k = 0; k < 8; k++) c = (c & 0x8000) != 0 ? (c << 1 ^ poly) & 0xFFFF : c << 1 & 0xFFFF;
        }
        return c;
    }

    /** {длина данных, название} или null. Ищем только 16-битные суммы: короткие слишком часто совпадают случайно. */
    static Object[] checksum(byte[] b) {
        int[][] algs = {{0x1021, 0}, {0x1021, 0xFFFF}, {0x1021, 0x1D0F}, {0x8005, 0}, {0x8005, 0xFFFF}};
        String[] names = {"CRC-16/XMODEM", "CRC-16/CCITT-FALSE", "CRC-16/AUG-CCITT", "CRC-16/BUYPASS", "CRC-16/CMS (CC11xx)"};
        for (int n = Math.min(b.length - 2, 64); n >= 3; n--) {
            int got = (b[n] & 255) << 8 | b[n + 1] & 255;
            for (int a = 0; a < algs.length; a++)
                if (got != 0 && crc16(b, 0, n, algs[a][0], algs[a][1]) == got) return new Object[] {n, names[a]};
        }
        return null;
    }

    /** Декодирование манчестера, если вся строка ему подчиняется; иначе null. */
    public static String manchester(String s) {
        if (s.length() < 40) return null;
        for (int o = 0; o < 2; o++) {
            int bad = 0, pairs = 0, change = 0;
            StringBuilder r = new StringBuilder();
            for (int i = o; i + 1 < s.length(); i += 2) {
                pairs++;
                if (s.charAt(i) == s.charAt(i + 1)) bad++;
                r.append(s.charAt(i));
                int k = r.length();
                if (k > 1 && r.charAt(k - 1) != r.charAt(k - 2)) change++;
            }
            // Чистая 1010 тоже «подчиняется», поэтому требуем, чтобы биты менялись
            if (bad <= pairs * 0.02 && change > pairs * 0.15) return r.toString();
        }
        return null;
    }

    /** Кадр двоичной посылки: преамбула, синхрослово, данные. */
    public static Frame describe(String raw, String mod, double baud) {
        Frame f = new Frame("Цифровая посылка");
        f.mod = mod;
        // Самый длинный участок чередования считаем преамбулой
        int best = 0, start = 0, at = 0;
        for (int i = 1; i <= raw.length(); i++) {
            if (i == raw.length() || raw.charAt(i) == raw.charAt(i - 1)) {
                if (i - start > best) { best = i - start; at = start; }
                start = i;
            }
        }
        String body = raw;
        boolean pre = best >= 14;
        int syncAt = -1;
        String[] sync = null;
        for (String[] s : SYNCS) {
            int p = raw.indexOf(s[0], pre ? Math.max(0, at + best - 20) : 0);
            if (p >= 0 && (!pre || p <= at + best + 24)) { syncAt = p; sync = s; break; }
        }
        String line = "NRZ, один бит на символ";
        if (sync != null) body = raw.substring(syncAt + sync[0].length());
        else if (pre) body = raw.substring(at + best - 1);
        String m = manchester(body.length() >= 40 ? body : raw);
        if (m != null) { line = String.format(Locale.US, "манчестер, данные %.0f бит/с", baud / 2); body = m; }
        f.code = line;
        if (pre) f.field("преамбула", best + " бит 1010… (настройка приёмника)");
        if (sync != null) f.field("синхрослово", sync[1]);
        f.bits = body;
        byte[] b = bytes(body);
        Object[] c = pre || sync != null ? checksum(b) : null;
        if (c != null) {
            int n = (Integer) c[0];
            f.field("данные", n + " байт: " + hex(body.substring(0, n * 8)));
            f.field("контрольная сумма", hex(body.substring(n * 8, n * 8 + 16)) + ", " + c[1] + ", сошлась");
            f.bits = body.substring(0, n * 8 + 16);
            b = java.util.Arrays.copyOf(b, n);
        } else f.field("данные", body.length() + " бит, контрольная сумма не опознана");
        String t = ascii(b);
        if (t != null) { f.type = "текст ASCII"; f.field("текст", t); }
        else f.type = "двоичные данные, протокол не опознан";
        return f;
    }
}
