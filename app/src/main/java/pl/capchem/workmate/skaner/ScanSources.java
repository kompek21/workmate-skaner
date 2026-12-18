package pl.capchem.workmate.skaner;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Inne drogi, którymi skaner może podać kod, poza klawiszami:
 *  1) broadcast od aplikacji skanera (popularne akcje chińskich terminali),
 *  2) bezpośredni odczyt portu szeregowego modułu skanującego (np. /dev/ttyWK1) — plan awaryjny.
 */
public final class ScanSources {

    public interface Sink { void onScan(String code, String source); }

    /** Akcje broadcastów spotykane w terminalach z Androidem (różni producenci modułów i ODM). */
    static final String[] ACTIONS = {
            "android.intent.ACTION_DECODE_DATA",
            "android.intent.action.SCANRESULT",
            "android.intent.action.DECODE_DATA",
            "android.intent.action.SCANNER_RESULT",
            "com.android.server.scannerservice.broadcast",
            "com.android.scanner.ACTION_DATA_CODE_RECEIVED",
            "com.android.serial.BARCODEPORT_RECEIVEDDATA_ACTION",
            "com.android.decodewedge.decode_action",
            "com.scanner.broadcast",
            "com.barcode.sendBroadcast",
            "scan.rcv.message",
            "nlscan.action.SCANNER_RESULT",
            "com.xcheng.scanner.action.BARCODE_DECODING_BROADCAST",
            "com.kte.scan.result",
            "com.soten.scan.result",
            "com.soten.scanner.broadcast",
            "android.intent.action.BARCODE_DATA",
    };

    /** Nazwy pól z kodem, sprawdzane najpierw. */
    static final String[] KEYS = {
            "barcode_string", "barcodeData", "barcode", "barocode", "scannerdata", "SCAN_BARCODE1", "data", "DATA",
            "value", "scan_result", "result", "code", "decode_data", "BARCODE", "text",
    };

    private final Context ctx;
    private final Sink sink;
    private final Handler main = new Handler(Looper.getMainLooper());
    private BroadcastReceiver receiver;
    private Thread serialThread;
    private volatile boolean serialRun;

    public ScanSources(Context ctx, Sink sink) {
        this.ctx = ctx.getApplicationContext();
        this.sink = sink;
    }

    // ---------------- broadcast ----------------

    public void startBroadcast() {
        if (receiver != null) return;
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                String code = extract(i);
                ScanLog.add("BROADCAST " + i.getAction() + " → " + describe(i.getExtras()));
                if (code != null && !code.isEmpty()) sink.onScan(code, "broadcast");
            }
        };
        IntentFilter f = new IntentFilter();
        for (String a : ACTIONS) f.addAction(a);
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED);
        else ctx.registerReceiver(receiver, f);
    }

    public void stopBroadcast() {
        if (receiver == null) return;
        try { ctx.unregisterReceiver(receiver); } catch (IllegalArgumentException ignored) {}
        receiver = null;
    }

    static String extract(Intent i) {
        Bundle b = i.getExtras();
        if (b == null) return null;
        for (String k : KEYS) {
            String v = asText(b.get(k));
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        for (String k : b.keySet()) {               // nieznana nazwa pola: pierwszy sensowny tekst
            String v = asText(b.get(k));
            if (v != null && v.trim().length() >= 3) return v.trim();
        }
        return null;
    }

    static String asText(Object o) {
        if (o instanceof String) return (String) o;
        if (o instanceof CharSequence) return o.toString();
        if (o instanceof byte[]) return new String((byte[]) o, StandardCharsets.UTF_8);
        return null;
    }

    static String describe(Bundle b) {
        if (b == null) return "(brak danych)";
        StringBuilder s = new StringBuilder();
        for (String k : b.keySet()) {
            Object v = b.get(k);
            String t = v instanceof byte[] ? "bytes:" + new String((byte[]) v, StandardCharsets.UTF_8) : String.valueOf(v);
            s.append(k).append('=').append(ScanLog.show(t)).append("  ");
        }
        return s.toString();
    }

    // ---------------- port szeregowy (plan awaryjny) ----------------

    public void startSerial(String path) {
        if (serialThread != null) return;
        serialRun = true;
        serialThread = new Thread(() -> readSerial(path), "skaner-serial");
        serialThread.setDaemon(true);
        serialThread.start();
    }

    public void stopSerial() {
        serialRun = false;
        if (serialThread != null) serialThread.interrupt();
        serialThread = null;
    }

    private void readSerial(String path) {
        ScanLog.add("PORT otwieram " + path);
        final StringBuilder buf = new StringBuilder();
        final Runnable flush = () -> {
            String code;
            synchronized (buf) { code = buf.toString().trim(); buf.setLength(0); }
            if (!code.isEmpty()) { ScanLog.add("PORT kod: " + ScanLog.show(code)); sink.onScan(code, "port"); }
        };
        try (InputStream in = new FileInputStream(path)) {
            ScanLog.add("PORT otwarty — czekam na skan");
            byte[] b = new byte[256];
            while (serialRun) {
                int n = in.read(b);
                if (n < 0) break;
                if (n == 0) continue;
                String chunk = new String(b, 0, n, StandardCharsets.UTF_8);
                boolean end = chunk.indexOf('\r') >= 0 || chunk.indexOf('\n') >= 0;
                synchronized (buf) { buf.append(chunk); }
                main.removeCallbacks(flush);
                if (end) main.post(flush); else main.postDelayed(flush, 120);   // skaner bez znaku końca: krótka cisza = koniec kodu
            }
        } catch (IOException | SecurityException e) {
            ScanLog.add("PORT błąd: " + e.getClass().getSimpleName() + ": " + e.getMessage()
                    + " (brak uprawnień do portu albo zajęty przez aplikację skanera)");
        }
        ScanLog.add("PORT zamknięty");
    }
}
