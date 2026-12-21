package pl.capchem.workmate.skaner;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Wysyła dziennik klawiatury do panelu WorkMate (Dział IT → Test skanerów), kilka sekund po ostatnim zdarzeniu.
 * Najpierw po nazwie, potem po IP — certyfikat zawsze sprawdzany dla nazwy workmate.capchem.com.pl.
 */
public final class Uploader {
    private static final String HOST = "workmate.capchem.com.pl";
    private static final String[] BASES = {"https://192.168.219.23:1111", "https://" + HOST + ":1111"};
    private static final String SID = "app" + Long.toString(System.currentTimeMillis(), 36);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Context app;
    private static volatile String status = "Dziennik wyśle się do panelu po pierwszym skanie.";
    private static final Runnable SEND = () -> new Thread(Uploader::send, "skaner-wysylka").start();

    private Uploader() {}

    public static void init(Context c) { if (app == null) app = c.getApplicationContext(); }

    public static String status() { return status; }

    /** Po każdym wpisie w dzienniku: wyślij 3 s po ostatnim (cały skan w jednym wysłaniu). */
    public static void schedule() {
        if (app == null) return;
        MAIN.removeCallbacks(SEND);
        MAIN.postDelayed(SEND, 3000);
    }

    public static void sendNow() { MAIN.removeCallbacks(SEND); SEND.run(); }

    private static void send() {
        String body;
        try { body = json(); } catch (Exception e) { status = "✗ błąd danych: " + e.getMessage(); return; }
        String err = "";
        for (String base : BASES) {
            try {
                post(base, body);
                status = "✓ Wysłano do panelu WorkMate " + new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date())
                        + " (" + base.replace("https://", "") + ") — Dział IT → Test skanerów";
                return;
            } catch (Exception e) {
                err += "\n  " + base.replace("https://", "") + ": " + e.getClass().getSimpleName() + ": " + e.getMessage();
            }
        }
        status = "✗ Nie udało się wysłać do panelu:" + err;
    }

    /**
     * POST przez własne połączenie TLS: łączymy się z adresem (nazwa albo IP), ale zawsze prosimy serwer (SNI)
     * o certyfikat dla workmate.capchem.com.pl i sprawdzamy go normalnie. Po IP bez SNI WorkMate daje wewnętrzny
     * certyfikat, którego Android nie zna — stąd wcześniej „SSL handshake error”.
     */
    private static void post(String base, String body) throws IOException {
        String addr = base.replace("https://", "").replace(":1111", "");
        byte[] data = body.getBytes(StandardCharsets.UTF_8);
        Socket raw = new Socket();
        raw.connect(new InetSocketAddress(addr, 1111), 4000);
        raw.setSoTimeout(8000);
        SSLSocketFactory f = (SSLSocketFactory) SSLSocketFactory.getDefault();
        try (SSLSocket s = (SSLSocket) f.createSocket(raw, HOST, 1111, true)) {
            SSLParameters p = s.getSSLParameters();
            p.setServerNames(Collections.singletonList(new SNIHostName(HOST)));
            s.setSSLParameters(p);
            s.startHandshake();                                         // łańcuch certyfikatu sprawdza Android
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(HOST, s.getSession()))
                throw new SSLPeerUnverifiedException("certyfikat nie jest dla " + HOST);
            OutputStream o = s.getOutputStream();
            String head = "POST /api/scanner/diag HTTP/1.1\r\nHost: " + HOST + ":1111\r\n"
                    + "Content-Type: application/json; charset=utf-8\r\nContent-Length: " + data.length + "\r\nConnection: close\r\n\r\n";
            o.write(head.getBytes(StandardCharsets.US_ASCII));
            o.write(data);
            o.flush();
            BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
            String status = r.readLine();                               // „HTTP/1.1 200 OK”
            int code = 0;
            if (status != null && status.split(" ").length > 1) {
                try { code = Integer.parseInt(status.split(" ")[1]); } catch (NumberFormatException ignored) {}
            }
            if (code == 429) throw new IOException("serwer: za szybko, wyślę przy następnym skanie");
            if (code != 200) throw new IOException("odpowiedź serwera: " + status);
        }
    }

    private static String json() throws Exception {
        JSONObject o = new JSONObject();
        o.put("sid", SID);
        o.put("device", "WorkMate Skaner · " + Build.MANUFACTURER + " " + Build.MODEL);
        o.put("ua", "WorkMateSkaner/" + BuildConfigLite.VERSION + " Android " + Build.VERSION.RELEASE + " " + Build.DISPLAY);
        JSONObject sum = new JSONObject();
        sum.put("fields", new JSONObject());
        sum.put("kbd", String.valueOf(Settings.Secure.getString(app.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD)));
        sum.put("clip", Prefs.clipboard(app) ? "on" : "off");
        o.put("summary", sum);
        JSONArray ev = new JSONArray();
        List<String> lines = ScanLog.chronological();
        int t = 0;
        for (String line : lines) {
            JSONObject e = new JSONObject();
            e.put("t", t++);
            e.put("type", "log");
            e.put("v", "app");
            e.put("val", line);
            ev.put(e);
        }
        o.put("events", ev);
        return o.toString();
    }
}
