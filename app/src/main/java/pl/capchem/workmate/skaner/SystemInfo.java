package pl.capchem.workmate.skaner;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.provider.Settings;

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
        b.append("=== koniec ===");
        ScanLog.add(b.toString());
    }
}
