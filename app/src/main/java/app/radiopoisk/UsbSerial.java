package app.radiopoisk;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Последовательный порт USB CDC, по которому отвечает tinySA. */
final class UsbSerial {
    interface Ready { void done(InputStream in, OutputStream out, String error); }

    private static final String ACTION = "app.radiopoisk.USB";
    private static final int[][] IDS = {{0x0483, 0x5740}, {0x1781, 0x0A44}};

    private UsbSerial() {}

    /** Ответ приходит в главный поток. */
    static void open(Context c, Ready r) {
        UsbManager m = (UsbManager) c.getSystemService(Context.USB_SERVICE);
        UsbDevice found = null;
        for (UsbDevice d : m.getDeviceList().values())
            for (int[] id : IDS) if (d.getVendorId() == id[0] && d.getProductId() == id[1]) found = d;
        if (found == null) { r.done(null, null, "tinySA не найден. Включите прибор и проверьте кабель OTG с передачей данных"); return; }
        final UsbDevice dev = found;
        if (m.hasPermission(dev)) { connect(m, dev, r); return; }
        BroadcastReceiver br = new BroadcastReceiver() {
            @Override public void onReceive(Context x, Intent i) {
                c.unregisterReceiver(this);
                if (m.hasPermission(dev)) connect(m, dev, r); else r.done(null, null, "Нет разрешения на USB");
            }
        };
        IntentFilter f = new IntentFilter(ACTION);
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(br, f, Context.RECEIVER_NOT_EXPORTED); else c.registerReceiver(br, f);
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        m.requestPermission(dev, PendingIntent.getBroadcast(c, 0, new Intent(ACTION).setPackage(c.getPackageName()), flags));
    }

    private static void connect(UsbManager m, UsbDevice dev, Ready r) {
        UsbDeviceConnection con = m.openDevice(dev);
        if (con == null) { r.done(null, null, "Не удалось открыть tinySA"); return; }
        UsbEndpoint in = null, out = null;
        int control = 0;
        for (int i = 0; i < dev.getInterfaceCount(); i++) {
            UsbInterface f = dev.getInterface(i);
            if (f.getInterfaceClass() == UsbConstants.USB_CLASS_COMM) { control = f.getId(); con.claimInterface(f, true); }
            if (f.getInterfaceClass() != UsbConstants.USB_CLASS_CDC_DATA) continue;
            con.claimInterface(f, true);
            for (int k = 0; k < f.getEndpointCount(); k++) {
                UsbEndpoint e = f.getEndpoint(k);
                if (e.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
                if (e.getDirection() == UsbConstants.USB_DIR_IN) in = e; else out = e;
            }
        }
        if (in == null || out == null) { con.close(); r.done(null, null, "У прибора не нашёлся порт данных"); return; }
        byte[] line = {0, (byte) 0xC2, 1, 0, 0, 0, 8}; // 115200, 8N1
        con.controlTransfer(0x21, 0x20, 0, control, line, line.length, 1000);
        con.controlTransfer(0x21, 0x22, 3, control, null, 0, 1000); // DTR и RTS
        r.done(new In(con, in), new Out(con, out), null);
    }

    private static final class In extends InputStream {
        private final UsbDeviceConnection con;
        private final UsbEndpoint ep;
        private final byte[] buf = new byte[4096];
        private int pos, len;
        private volatile boolean closed;

        In(UsbDeviceConnection c, UsbEndpoint e) { con = c; ep = e; }

        @Override public int read() throws IOException {
            for (int wait = 0; pos >= len; wait++) { // широкий проход с узким фильтром может длиться десятки секунд
                if (closed) return -1;
                if (wait > 120) throw new IOException("прибор не отвечает");
                len = con.bulkTransfer(ep, buf, buf.length, 1000);
                pos = 0;
            }
            return buf[pos++] & 255;
        }

        @Override public void close() { if (!closed) { closed = true; con.close(); } }
    }

    private static final class Out extends OutputStream {
        private final UsbDeviceConnection con;
        private final UsbEndpoint ep;

        Out(UsbDeviceConnection c, UsbEndpoint e) { con = c; ep = e; }

        @Override public void write(int b) throws IOException { write(new byte[] {(byte) b}); }
        @Override public void write(byte[] b) throws IOException { if (con.bulkTransfer(ep, b, b.length, 2000) != b.length) throw new IOException("команда не ушла"); }
        @Override public void write(byte[] b, int off, int n) throws IOException { write(java.util.Arrays.copyOfRange(b, off, off + n)); }
    }
}
