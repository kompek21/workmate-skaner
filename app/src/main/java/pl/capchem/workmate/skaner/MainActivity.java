package pl.capchem.workmate.skaner;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Ekran aplikacji: włączenie klawiatury, ustawienia i diagnostyka (co skaner wysyła). */
public class MainActivity extends Activity {

    private static final String TEST_URL = "https://workmate.capchem.com.pl:1111/skaner";

    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView state, log;
    private ScanSources spy;           // gdy klawiatura nie jest wybrana — tylko podgląd broadcastów
    private final Runnable tick = new Runnable() {
        @Override public void run() { refreshLog(); main.postDelayed(this, 1000); }
    };

    private static boolean sysDumped;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Uploader.init(this);
        if (!sysDumped) {                                                   // trafi też do panelu
            sysDumped = true;
            new Thread(() -> { NetCheck.run(this); SystemInfo.dump(this); }).start();
        }
        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        root.setPadding(p, p, p, p);
        sv.addView(root);
        setContentView(sv);

        title(root, "WorkMate Skaner");
        text(root, "Klawiatura dla terminali T60EX: kod ze skanera trafia do każdej aplikacji — WorkMate, MES, Chrome. "
                + "Ustaw ją raz na terminalu (kroki 1 i 2).");

        state = text(root, "");
        state.setTypeface(Typeface.DEFAULT_BOLD);

        button(root, "1. Włącz klawiaturę „WorkMate Skaner”", v -> startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)));
        button(root, "2. Wybierz ją jako klawiaturę", v -> {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showInputMethodPicker();
        });
        button(root, "3. Test: otwórz test skanera w WorkMate", v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(TEST_URL))); }
            catch (Exception e) { toast("Nie udało się otworzyć przeglądarki."); }
        });

        EditText test = new EditText(this);
        test.setHint("albo zeskanuj tutaj");
        test.setSingleLine(true);
        test.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        root.addView(test);

        title(root, "Ustawienia");
        check(root, "Odbieraj kody wysyłane broadcastem przez aplikację skanera", "broadcast", Prefs.broadcast(this));
        check(root, "Wpisuj kod, który skaner wrzuca do schowka", "clipboard", Prefs.clipboard(this));
        check(root, "Dodaj Enter po kodzie z broadcastu / portu / schowka", "enterAfter", Prefs.enterAfter(this));
        check(root, "Czytaj kod prosto z portu skanera (T60EX — zalecane, włączone domyślnie)", "serial", Prefs.serial(this));
        EditText path = new EditText(this);
        path.setSingleLine(true);
        path.setText(Prefs.serialPath(this));
        path.setOnFocusChangeListener((v, has) -> { if (!has) Prefs.put(this, "serialPath", path.getText().toString().trim()); });
        root.addView(path);
        text(root, "Port skanera Soten T60EX: /dev/tty1WK1. Zmiany działają od następnego pola tekstowego.");

        title(root, "Diagnostyka — co dostała klawiatura (wysyła się sama do panelu WorkMate)");
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(btns);
        smallButton(btns, "Wyczyść", v -> { ScanLog.clear(); refreshLog(); });
        smallButton(btns, "Wyślij do panelu", v -> { Uploader.sendNow(); toast("Wysyłam…"); });
        smallButton(btns, "Kopiuj", v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) { cm.setPrimaryClip(ClipData.newPlainText("skaner", ScanLog.dump())); toast("Skopiowano — wklej w wiadomości do IT"); }
        });
        button(root, "Test sieci i DNS (wynik idzie do panelu)", v -> { new Thread(() -> NetCheck.run(this)).start(); toast("Testuję sieć — wynik za kilka sekund"); });
        button(root, "Przeanalizuj aplikację skanera Soten (do dziennika)", v -> { new Thread(() -> ApkStrings.dump(this, "com.soten.scannerservice")).start(); toast("Analizuję — wynik za chwilę w dzienniku i w panelu"); });
        button(root, "Pokaż usługi skanera w systemie (do dziennika)", v -> { SystemInfo.dump(this); refreshLog(); toast("Dopisane na górze dziennika"); });
        log = text(root, "");
        log.setTypeface(Typeface.MONOSPACE);
        log.setTextSize(11);
        log.setTextIsSelectable(true);
    }

    @Override protected void onResume() {
        super.onResume();
        refreshState();
        boolean selected = isSelected();
        if (!selected && spy == null && Prefs.broadcast(this)) { spy = new ScanSources(this, (c, s) -> {}); spy.startBroadcast(); }
        if (selected && spy != null) { spy.stopBroadcast(); spy = null; }
        main.post(tick);
    }

    @Override protected void onPause() {
        main.removeCallbacks(tick);
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (spy != null) spy.stopBroadcast();
        super.onDestroy();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) refreshState();            // po powrocie z wyboru klawiatury
    }

    private boolean isEnabled() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm == null) return false;
        for (InputMethodInfo i : imm.getEnabledInputMethodList()) if (getPackageName().equals(i.getPackageName())) return true;
        return false;
    }

    private boolean isSelected() {
        String cur = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        return cur != null && cur.startsWith(getPackageName() + "/");
    }

    private void refreshState() {
        boolean en = isEnabled(), sel = isSelected();
        state.setText((en ? "✓ Klawiatura włączona" : "✗ Klawiatura wyłączona — krok 1")
                + "\n" + (sel ? "✓ Wybrana jako klawiatura — skaner powinien działać wszędzie" : "✗ Nie jest wybrana — krok 2"));
        state.setTextColor(en && sel ? Color.rgb(0x3d, 0xdc, 0x97) : Color.rgb(0xf5, 0xc4, 0x51));
    }

    private void refreshLog() { if (log != null) log.setText(Uploader.status() + "\n\n" + ScanLog.dump()); }

    // ---------------- drobne pomocniki widoku ----------------

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void title(LinearLayout root, String s) {
        TextView t = text(root, s);
        t.setTextSize(20);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(14), 0, dp(4));
    }

    private TextView text(LinearLayout root, String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(14);
        t.setPadding(0, dp(4), 0, dp(4));
        root.addView(t);
        return t;
    }

    private void button(LinearLayout root, String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        root.addView(b, lp);
    }

    private void smallButton(LinearLayout row, String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        row.addView(b, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    }

    private void check(LinearLayout root, String label, String key, boolean value) {
        CheckBox c = new CheckBox(this);
        c.setText(label);
        c.setChecked(value);
        c.setOnCheckedChangeListener((v, on) -> Prefs.put(this, key, on));
        root.addView(c);
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
