package pl.capchem.workmate.skaner;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Dziennik diagnostyczny w pamięci: co klawiatura dostała od skanera (klawisze, broadcasty, port). */
public final class ScanLog {
    private static final ArrayDeque<String> LINES = new ArrayDeque<>();
    private static final int MAX = 400;
    private static volatile String lastCode = "";

    private ScanLog() {}

    public static synchronized void add(String line) {
        String t = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date());
        LINES.addFirst(t + "  " + line);
        while (LINES.size() > MAX) LINES.removeLast();
        Uploader.schedule();
    }

    /** Od najstarszej do najnowszej (do wysłania do panelu). */
    public static synchronized List<String> chronological() {
        List<String> l = new ArrayList<>(LINES);
        Collections.reverse(l);
        return l;
    }

    public static synchronized String dump() {
        StringBuilder b = new StringBuilder();
        for (String s : LINES) b.append(s).append('\n');
        return b.length() == 0 ? "(pusto — zeskanuj coś przy włączonej klawiaturze WorkMate Skaner)" : b.toString();
    }

    public static synchronized void clear() { LINES.clear(); }

    public static void setLastCode(String c) { lastCode = c; }

    public static String lastCode() { return lastCode; }

    /** Znaki sterujące widoczne w logu: \r → ⏎, \n → ↵, \t → ⇥. */
    public static String show(CharSequence s) {
        if (s == null) return "null";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\r') b.append("⏎");
            else if (c == '\n') b.append("↵");
            else if (c == '\t') b.append("⇥");
            else if (c < 32) b.append(String.format(Locale.US, "\\x%02X", (int) c));
            else b.append(c);
        }
        return b.toString();
    }
}
