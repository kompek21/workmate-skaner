package pl.capchem.workmate.skaner;

import android.content.Context;
import android.content.SharedPreferences;

/** Ustawienia klawiatury (zmieniane na ekranie aplikacji WorkMate Skaner). */
public final class Prefs {
    private Prefs() {}

    static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("skaner", Context.MODE_PRIVATE);
    }

    /** Czytaj port szeregowy skanera bezpośrednio (plan awaryjny, domyślnie wyłączone). */
    public static boolean serial(Context c) { return sp(c).getBoolean("serial", true); }   // T60EX: działa tylko ta droga
    public static String serialPath(Context c) {
        String def = "/dev/tty1WK1";
        try {                                                          // port skanera z ustawień usługi Soten, jeśli jest
            String sys = android.provider.Settings.System.getString(c.getContentResolver(), "Barcode");
            if (sys != null && sys.startsWith("/dev/") && new java.io.File(sys).exists()) def = sys;
        } catch (Exception ignored) {}
        String v = sp(c).getString("serialPath", def);
        return "/dev/ttyWK1".equals(v) ? "/dev/tty1WK1" : v;          // poprawna nazwa portu skanera Soten T60
    }

    /** Dodaj Enter po kodzie, który przyszedł broadcastem albo z portu (skaner sam Entera wtedy nie wyśle). */
    public static boolean enterAfter(Context c) { return sp(c).getBoolean("enterAfter", true); }

    /** Wpisuj kod, który skaner wrzuca do schowka. */
    public static boolean clipboard(Context c) { return sp(c).getBoolean("clipboard", true); }

    /** Odbieraj kody wysyłane przez aplikację skanera jako broadcast. */
    public static boolean broadcast(Context c) { return sp(c).getBoolean("broadcast", true); }

    public static void put(Context c, String key, boolean v) { sp(c).edit().putBoolean(key, v).apply(); }
    public static void put(Context c, String key, String v) { sp(c).edit().putString(key, v).apply(); }
}
