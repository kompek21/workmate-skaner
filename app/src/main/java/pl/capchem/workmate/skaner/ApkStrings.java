package pl.capchem.workmate.skaner;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Analiza aplikacji skanera (np. com.soten.scannerservice): czyta tabelę napisów z jej kodu (classes*.dex)
 * i wypisuje te, które zdradzają, jak wysyła kod — akcje broadcastów, nazwy pól, metody wpisywania tekstu.
 */
public final class ApkStrings {
    private ApkStrings() {}

    private static final Pattern NOISE = Pattern.compile(
            "(^abc_|^mtrl_|^design_|^material_|^m3_|^Widget_|^TextAppearance|^Theme|^Base_|ActionBar|ActionMode|ActionMenu|Fragment|ViewModel|"
                    + "Snackbar|FloatingAction|Chip|TextInputLayout|Constraint|RecyclerView|Emoji|Metadata|LiveData|Typeface|PathData|Accessibility|"
                    + "Tint|tint|AppCompat|Menu|Toolbar|Drawable|Shape|Motion|Slider|Tab|Dialog|Transition|Lifecycle|Savedstate)");

    private static final Pattern INTERESTING = Pattern.compile(
            "(?i).*(scan|barcode|decode|broadcast|action|intent|extra|keyevent|inject|instrument|sendstring|committext|"
                    + "settext|inputconnection|inputmethod|clipboard|clipdata|paste|accessib|keyboard|wedge|output|mode|prefix|suffix|"
                    + "serial|tty|baud|soten|result|data|string).*");

    public static void dump(Context c, String pkg) {
        StringBuilder out = new StringBuilder("=== KOD APLIKACJI " + pkg + " ===\n");
        try {
            ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg, 0);
            Set<String> found = new LinkedHashSet<>();
            for (String path : new String[]{ai.sourceDir}) {
                out.append("plik: ").append(path).append('\n');
                try (ZipFile z = new ZipFile(path)) {
                    Enumeration<? extends ZipEntry> en = z.entries();
                    boolean anyDex = false;
                    while (en.hasMoreElements()) {
                        ZipEntry e = en.nextElement();
                        if (!e.getName().matches("classes\\d*\\.dex")) continue;
                        anyDex = true;
                        try (InputStream in = z.getInputStream(e)) { strings(readAll(in), found); }
                    }
                    if (!anyDex) out.append("(brak classes.dex w APK — kod jest w pliku .odex/.vdex obok, nieczytelny tą metodą)\n");
                }
            }
            // najpierw to, co zdradza działanie usługi; bez śmieci z bibliotek (androidx, material, zasoby)
            List<String> soten = new ArrayList<>(), dotted = new ArrayList<>(), keys = new ArrayList<>(), other = new ArrayList<>();
            for (String x : found) {
                if (x.length() < 3 || x.length() > 140) continue;
                String l = x.toLowerCase(Locale.ROOT);
                if (l.contains("soten")) { if (!x.startsWith("L")) soten.add(x); else if (x.contains("$") == false) soten.add(x); continue; }
                if (x.endsWith(".java") || x.endsWith(".kt") || x.startsWith("L") || x.startsWith("[") || x.startsWith("(")) continue;
                if (NOISE.matcher(x).find()) continue;
                if (x.matches("[a-z][a-z0-9_]*(\\.[A-Za-z0-9_$]+){2,}")) {
                    if (!x.startsWith("android.view") && !x.startsWith("androidx") && !x.startsWith("com.google") && !x.startsWith("android.widget")
                            && !x.startsWith("android.support") && !x.startsWith("java.") && !x.startsWith("kotlin")) dotted.add(x);
                    continue;
                }
                if (x.matches("[a-z][a-z0-9]*(_[a-z0-9]+)+") || x.matches("[a-z]+[A-Z][A-Za-z0-9]*")) {
                    if (INTERESTING.matcher(x).matches()) keys.add(x);
                    continue;
                }
                if (INTERESTING.matcher(x).matches() && !x.matches(".*[A-Z][a-z]+_[a-z].*")) other.add(x);
            }
            int n = 0;
            for (List<String> grp : Arrays.asList(soten, dotted, keys, other)) {
                out.append(grp == soten ? "-- soten --\n" : grp == dotted ? "-- nazwy (akcje, pakiety, klucze) --\n" : grp == keys ? "-- pola/ustawienia --\n" : "-- inne --\n");
                for (String x : grp) {
                    out.append(ScanLog.show(x)).append('\n');
                    if (++n >= 500) break;
                }
                if (n >= 500) { out.append("… (ucięte)\n"); break; }
            }
            out.append("(napisów pasujących: ").append(n).append(")\n");
        } catch (PackageManager.NameNotFoundException e) {
            out.append("brak aplikacji ").append(pkg).append('\n');
        } catch (Exception e) {
            out.append("błąd: ").append(e).append('\n');
        }
        out.append("=== koniec ===");
        ScanLog.add(out.toString());
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toByteArray();
    }

    /** Tabela napisów DEX: string_ids_size @0x38, string_ids_off @0x3C; każdy napis = ULEB128 długość + MUTF-8. */
    static void strings(byte[] dex, Set<String> out) {
        ByteBuffer bb = ByteBuffer.wrap(dex).order(ByteOrder.LITTLE_ENDIAN);
        int count = bb.getInt(0x38), off = bb.getInt(0x3C);
        for (int i = 0; i < count; i++) {
            int p = bb.getInt(off + i * 4);
            while ((dex[p] & 0x80) != 0) p++;     // pomiń ULEB128 (długość w znakach UTF-16)
            p++;
            int end = p;
            while (end < dex.length && dex[end] != 0) end++;
            out.add(new String(dex, p, end - p, StandardCharsets.UTF_8));
        }
    }
}
