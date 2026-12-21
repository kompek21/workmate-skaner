package pl.capchem.workmate.skaner;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.net.Uri;
import android.provider.Settings;

import java.io.BufferedReader;
import java.io.InputStreamReader;

import java.util.List;
import java.util.Locale;

/** Diagnostyka: jakie aplikacje/usługi skanera są w systemie i czy skaner działa jako usługa ułatwień dostępu. */
public final class SystemInfo {
    private SystemInfo() {}

    private static final String[] HINTS = {"scan", "barcode", "soten", "serial", "keytool", "decode", "wedge", "uhf", "rfid", "hugerock", "pda"};

    public static void dump(Context c) {
        StringBuilder b = new StringBuilder();
        b.append("=== SYSTEM ===\n");
        b.append("Model: ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL)
                .append(" · Android ").append(android.os.Build.VERSION.RELEASE).append(" · ").append(android.os.Build.DISPLAY).append('\n');
        b.append("Klawiatura domyślna: ").append(Settings.Secure.getString(c.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD)).append('\n');
        b.append("Ułatwienia dostępu (włączone usługi): ")
                .append(Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)).append('\n');
        PackageManager pm = c.getPackageManager();
        int flags = PackageManager.GET_ACTIVITIES | PackageManager.GET_SERVICES | PackageManager.GET_RECEIVERS;
        List<PackageInfo> all;
        try { all = pm.getInstalledPackages(flags); }
        catch (Exception e) { all = pm.getInstalledPackages(0); b.append("(lista bez komponentów: ").append(e.getMessage()).append(")\n"); }
        for (PackageInfo p : all) {
            String name = p.packageName.toLowerCase(Locale.ROOT);
            String label = String.valueOf(p.applicationInfo != null ? p.applicationInfo.loadLabel(pm) : "").toLowerCase(Locale.ROOT);
            boolean hit = false;
            for (String h : HINTS) if (name.contains(h) || label.contains(h)) { hit = true; break; }
            if (!hit || p.packageName.equals(c.getPackageName())) continue;
            b.append("\n▶ ").append(p.packageName).append("  „").append(p.applicationInfo != null ? p.applicationInfo.loadLabel(pm) : "")
                    .append("”  v").append(p.versionName).append('\n');
            if (p.activities != null) for (ActivityInfo a : p.activities) b.append("   ekran: ").append(a.name).append(a.exported ? " (dostępny)" : "").append('\n');
            if (p.services != null) for (ServiceInfo s : p.services)
                b.append("   usługa: ").append(s.name).append(s.permission != null ? " [" + s.permission + "]" : "").append('\n');
            if (p.receivers != null) for (ActivityInfo r : p.receivers) b.append("   odbiornik: ").append(r.name).append('\n');
        }
        b.append("\n=== USTAWIENIA SYSTEMU (scan/soten/barcode) ===\n");
        for (Uri u : new Uri[]{Settings.System.CONTENT_URI, Settings.Global.CONTENT_URI, Settings.Secure.CONTENT_URI}) {
            try (Cursor cur = c.getContentResolver().query(u, new String[]{"name", "value"}, null, null, null)) {
                if (cur == null) { b.append(u.getLastPathSegment()).append(": brak dostępu\n"); continue; }
                while (cur.moveToNext()) {
                    String n = cur.getString(0), v = cur.getString(1);
                    String l = (n == null ? "" : n).toLowerCase(Locale.ROOT);
                    if (l.contains("scan") || l.contains("soten") || l.contains("barcode") || l.contains("wedge") || l.contains("tty") || l.contains("decode"))
                        b.append(u.getLastPathSegment()).append(": ").append(n).append(" = ").append(v).append('\n');
                }
            } catch (Exception e) { b.append(u.getLastPathSegment()).append(": ").append(e.getClass().getSimpleName()).append(' ').append(e.getMessage()).append('\n'); }
        }
        b.append("=== WŁAŚCIWOŚCI (getprop: scan/soten/barcode/tty) ===\n");
        try {
            Process pr = Runtime.getRuntime().exec(new String[]{"getprop"});
            BufferedReader r = new BufferedReader(new InputStreamReader(pr.getInputStream()));
            String line;
            while ((line = r.readLine()) != null) {
                String l = line.toLowerCase(Locale.ROOT);
                if (l.contains("scan") || l.contains("soten") || l.contains("barcode") || l.contains("tty") || l.contains("wedge")) b.append(line).append('\n');
            }
        } catch (Exception e) { b.append("getprop: ").append(e.getMessage()).append('\n'); }
        b.append("=== PORTY ===\n");
        for (String path : new String[]{"/dev/tty1WK1", "/dev/ttyWK1", "/dev/ttyMT2"}) {
            java.io.File f = new java.io.File(path);
            b.append(path).append(": ").append(f.exists() ? "jest" : "brak").append(f.exists() ? (f.canRead() ? ", odczyt OK" : ", odczyt ZABRONIONY") : "").append('\n');
        }
        b.append("=== koniec ===");
        ScanLog.add(b.toString());
    }
}
