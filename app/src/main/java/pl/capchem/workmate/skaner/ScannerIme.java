package pl.capchem.workmate.skaner;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * Klawiatura WorkMate Skaner.
 *
 * Problem T60EX: aplikacja skanera wysyła cały kod jako jedno zdarzenie klawiatury z tekstem
 * (KeyEvent ACTION_MULTIPLE / KEYCODE_UNKNOWN). Zwykłe natywne pola Androida (pasek adresu Chrome)
 * to rozumieją, ale strony WWW i aplikacje na WebView (WorkMate, MES) — nie; dochodzi tylko Enter.
 * Klawiatura dostaje każde zdarzenie klawisza PRZED aplikacją, więc zamienia taki tekst na zwykłe
 * wpisanie (commitText), które działa w każdym polu: w Chrome, w WebView i w aplikacjach natywnych.
 *
 * Dodatkowo: kody z broadcastów aplikacji skanera i (opcjonalnie) prosto z portu szeregowego.
 */
public class ScannerIme extends InputMethodService implements ScanSources.Sink {

    private static final int BG = Color.rgb(0x15, 0x1d, 0x2a);
    private static final int KEY = Color.rgb(0x2d, 0x3a, 0x4d);
    private static final int KEY_SPECIAL = Color.rgb(0x3c, 0x4c, 0x64);
    private static final int KEY_ACCENT = Color.rgb(0x00, 0x52, 0x9B);
    private static final int OK = Color.rgb(0x7A, 0xB8, 0x00);

    private final Handler main = new Handler(Looper.getMainLooper());
    private ScanSources sources;
    private TextView status;
    private boolean shift, caps, pl;
    private long lastShiftTap;
    private String lastScan = "";
    private long lastScanAt;
    private ClipboardManager clip;
    private String clipLast = null;
    /** Skaner, który „wkleja” kod przez schowek (i zaraz go czyści): domyślna klawiatura może czytać schowek w tle. */
    private final ClipboardManager.OnPrimaryClipChangedListener clipListener = () -> {
        try {
            ClipData d = clip.getPrimaryClip();
            String t = d != null && d.getItemCount() > 0 && d.getItemAt(0).getText() != null ? d.getItemAt(0).getText().toString() : "";
            ScanLog.add("SCHOWEK zmiana: \"" + ScanLog.show(t) + "\"");
            if (Prefs.clipboard(this) && !t.trim().isEmpty() && !t.equals(clipLast) && t.length() <= 300) {
                clipLast = t;
                deliver(t, "schowek", Prefs.enterAfter(this));
            }
        } catch (Exception e) { ScanLog.add("SCHOWEK błąd: " + e.getMessage()); }
    };

    // ---------------- cykl życia ----------------

    @Override public void onCreate() {
        super.onCreate();
        Uploader.init(this);
        sources = new ScanSources(this, this);
        applySources();
        clip = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clip != null) clip.addPrimaryClipChangedListener(clipListener);
        ScanLog.add("KLAWIATURA uruchomiona");
    }

    @Override public void onDestroy() {
        if (sources != null) { sources.stopBroadcast(); sources.stopSerial(); }
        if (clip != null) clip.removePrimaryClipChangedListener(clipListener);
        super.onDestroy();
    }

    /** Ustawienia mogły się zmienić na ekranie aplikacji — stosujemy je przy każdym nowym polu. */
    private void applySources() {
        if (Prefs.broadcast(this)) sources.startBroadcast(); else sources.stopBroadcast();
        if (Prefs.serial(this)) sources.startSerial(Prefs.serialPath(this)); else sources.stopSerial();
    }

    @Override public void onStartInput(EditorInfo info, boolean restarting) {
        super.onStartInput(info, restarting);
        applySources();
        if (info != null && !restarting) ScanLog.add("POLE " + info.packageName + " typ=0x" + Integer.toHexString(info.inputType));
    }

    @Override public boolean onEvaluateFullscreenMode() { return false; }

    @Override public View onCreateInputView() { return buildKeyboard(); }

    @Override public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        if (!caps) shift = false;
        setInputView(buildKeyboard());
    }

    // ---------------- klawisze sprzętowe / ze skanera ----------------

    @Override public boolean onKeyMultiple(int keyCode, int count, KeyEvent e) {
        String chars = e.getCharacters();
        ScanLog.add("KLAWISZ ×" + count + " kod=" + KeyEvent.keyCodeToString(keyCode) + " tekst=" + ScanLog.show(chars));
        if (keyCode == KeyEvent.KEYCODE_UNKNOWN && chars != null && !chars.isEmpty()) {
            deliver(chars, "skaner (tekst)", false);       // Enter skaner wyśle sam, osobnym klawiszem
            return true;                                     // zjedzone: tekst wpisujemy sami, żeby nie poszedł dwa razy
        }
        return super.onKeyMultiple(keyCode, count, e);
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent e) {
        logKey("↓", keyCode, e);
        if (keyCode == KeyEvent.KEYCODE_UNKNOWN && e.getCharacters() != null && !e.getCharacters().isEmpty()) {
            deliver(e.getCharacters(), "skaner (tekst)", false);
            return true;
        }
        return super.onKeyDown(keyCode, e);
    }

    @Override public boolean onKeyUp(int keyCode, KeyEvent e) {
        logKey("↑", keyCode, e);
        return super.onKeyUp(keyCode, e);
    }

    private void logKey(String dir, int keyCode, KeyEvent e) {
        int uc = e.getUnicodeChar();
        ScanLog.add("KLAWISZ " + dir + " " + KeyEvent.keyCodeToString(keyCode)
                + (uc > 0 ? " znak='" + ScanLog.show(String.valueOf((char) uc)) + "'" : "")
                + (e.getCharacters() != null ? " tekst=" + ScanLog.show(e.getCharacters()) : "")
                + " urządzenie=" + e.getDeviceId() + (e.getRepeatCount() > 0 ? " powt=" + e.getRepeatCount() : ""));
    }

    // ---------------- kody z broadcastu / portu ----------------

    @Override public void onScan(String code, String source) {
        main.post(() -> deliver(code, source, Prefs.enterAfter(this)));
    }

    /** Wpisuje kod do bieżącego pola; ten sam kod z dwóch źródeł naraz wpisujemy raz. */
    private void deliver(String raw, String source, boolean enter) {
        String code = raw.replaceAll("[\\r\\n]+$", "");
        if (raw.endsWith("\r") || raw.endsWith("\n")) enter = enter || !source.startsWith("skaner");
        long now = SystemClock.uptimeMillis();
        if (code.equals(lastScan) && now - lastScanAt < 500) { ScanLog.add("POMINIĘTY duplikat z " + source); return; }
        lastScan = code; lastScanAt = now;
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) { ScanLog.add("BRAK POLA — kursor nie stoi w polu tekstowym (" + source + ")"); return; }
        ic.commitText(code, 1);
        if (enter) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER);
        ScanLog.setLastCode(code);
        ScanLog.add("WPISANO \"" + ScanLog.show(code) + "\" z: " + source + (enter ? " + Enter" : ""));
        if (status != null) { status.setText("✓ " + code); status.setTextColor(OK); }
    }

    // ---------------- klawiatura do ręcznego pisania ----------------

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private View buildKeyboard() {
        Context c = this;
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(3), dp(3), dp(3), dp(5));

        LinearLayout top = row(c);
        status = new TextView(c);
        String last = ScanLog.lastCode();
        status.setText(last.isEmpty() ? "Skaner gotowy — zeskanuj kod" : "Ostatni skan: " + last);
        status.setTextColor(last.isEmpty() ? Color.rgb(0x9f, 0xb0, 0xc8) : OK);
        status.setTextSize(13);
        status.setSingleLine(true);
        status.setGravity(Gravity.CENTER_VERTICAL);
        status.setPadding(dp(8), 0, dp(8), 0);
        top.addView(status, new LinearLayout.LayoutParams(0, dp(34), 1f));
        top.addView(key(c, "⌨ inna", KEY_SPECIAL, 0.32f, v -> {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showInputMethodPicker();
        }), new LinearLayout.LayoutParams(0, dp(34), 0.32f));
        root.addView(top);

        if (pl) root.addView(letters(c, "ąćęłńóśźż"));
        root.addView(letters(c, "1234567890"));
        root.addView(letters(c, "qwertyuiop"));
        root.addView(letters(c, "asdfghjkl"));

        LinearLayout r4 = row(c);
        r4.addView(key(c, caps ? "⇪" : "⇧", shift ? KEY_ACCENT : KEY_SPECIAL, 1.5f, v -> {
            long now = SystemClock.uptimeMillis();
            if (shift && now - lastShiftTap < 400) caps = true;      // dwuklik: stałe wielkie litery
            else if (caps) { caps = false; shift = false; }
            else shift = !shift;
            lastShiftTap = now;
            setInputView(buildKeyboard());
        }), lp(1.5f));
        for (char ch : "zxcvbnm".toCharArray()) r4.addView(charKey(c, ch), lp(1f));
        TextView del = key(c, "⌫", KEY_SPECIAL, 1.5f, v -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL));
        repeatOnHold(del, () -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL));
        r4.addView(del, lp(1.5f));
        root.addView(r4);

        LinearLayout r5 = row(c);
        r5.addView(key(c, pl ? "abc" : "ąę", pl ? KEY_ACCENT : KEY_SPECIAL, 1.2f, v -> { pl = !pl; setInputView(buildKeyboard()); }), lp(1.2f));
        for (String s : new String[]{"-", "/"}) r5.addView(key(c, s, KEY, 0.8f, v -> type(s)), lp(0.8f));
        r5.addView(key(c, "spacja", KEY, 3.2f, v -> type(" ")), lp(3.2f));
        for (String s : new String[]{".", "*"}) r5.addView(key(c, s, KEY, 0.8f, v -> type(s)), lp(0.8f));
        r5.addView(key(c, "⏎", KEY_ACCENT, 1.6f, v -> sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)), lp(1.6f));
        root.addView(r5);
        return root;
    }

    private LinearLayout letters(Context c, String chars) {
        LinearLayout r = row(c);
        for (char ch : chars.toCharArray()) r.addView(charKey(c, ch), lp(1f));
        return r;
    }

    private TextView charKey(Context c, char ch) {
        String s = String.valueOf(ch);
        String shown = (shift || caps) ? s.toUpperCase(Locale.ROOT) : s;
        return key(c, shown, KEY, 1f, v -> {
            type(shown);
            if (shift && !caps) { shift = false; setInputView(buildKeyboard()); }
        });
    }

    private void type(String s) {
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) ic.commitText(s, 1);
    }

    private LinearLayout row(Context c) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        return r;
    }

    private LinearLayout.LayoutParams lp(float w) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(46), w);
        p.setMargins(dp(2), dp(2), dp(2), dp(2));
        return p;
    }

    private TextView key(Context c, String label, int color, float weight, View.OnClickListener click) {
        TextView t = new TextView(c);
        t.setText(label);
        t.setTextColor(Color.WHITE);
        t.setTextSize(label.length() > 2 ? 14 : 19);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setClickable(true);
        t.setSoundEffectsEnabled(true);
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(6));
        t.setBackground(g);
        t.setOnClickListener(v -> { v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); click.onClick(v); });
        return t;
    }

    /** Przytrzymany ⌫ kasuje dalej. */
    private void repeatOnHold(View v, Runnable action) {
        final Runnable[] rep = new Runnable[1];
        rep[0] = () -> { action.run(); main.postDelayed(rep[0], 60); };
        v.setOnTouchListener((view, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_DOWN) main.postDelayed(rep[0], 450);
            else if (ev.getAction() == MotionEvent.ACTION_UP || ev.getAction() == MotionEvent.ACTION_CANCEL) main.removeCallbacks(rep[0]);
            return false;                                     // kliknięcie (pierwsze kasowanie) obsługuje onClick
        });
    }
}
