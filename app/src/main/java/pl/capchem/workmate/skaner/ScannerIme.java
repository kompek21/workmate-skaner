package pl.capchem.workmate.skaner;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.Html;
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
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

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

    private static final int BG = Color.rgb(0x10, 0x16, 0x22);
    private static final int KEY = Color.rgb(0x3a, 0x48, 0x5e);
    private static final int KEY_SPECIAL = Color.rgb(0x26, 0x31, 0x42);
    private static final int KEY_ACCENT = Color.rgb(0x00, 0x6a, 0xc7);
    private static final int KEY_PRESSED = Color.rgb(0x8f, 0xc3, 0xff);
    private static final int SHADOW = Color.rgb(0x07, 0x0b, 0x12);
    private static final int OK = Color.rgb(0x7A, 0xB8, 0x00);

    /** Przytrzymanie litery = polski znak. */
    private static final Map<Character, Character> PL = new HashMap<>();
    static {
        String a = "acelnoszx", b = "ąćęłńóśżź";
        for (int i = 0; i < a.length(); i++) PL.put(a.charAt(i), b.charAt(i));
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private ScanSources sources;
    private TextView status;
    private boolean shift, caps, symbols;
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

    private FrameLayout frame;
    private TextView preview;
    private final Runnable hidePreview = () -> { if (preview != null) preview.setVisibility(View.INVISIBLE); };

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private View buildKeyboard() {
        Context c = this;
        frame = new FrameLayout(c);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(3), dp(2), dp(3), dp(6));
        frame.addView(root, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        // pasek: ostatni skan + zmiana klawiatury
        LinearLayout top = row(c);
        status = new TextView(c);
        String last = ScanLog.lastCode();
        status.setText(last.isEmpty() ? "Skaner gotowy — zeskanuj kod" : "Ostatni skan: " + last);
        status.setTextColor(last.isEmpty() ? Color.rgb(0x9f, 0xb0, 0xc8) : OK);
        status.setTextSize(13);
        status.setSingleLine(true);
        status.setGravity(Gravity.CENTER_VERTICAL);
        status.setPadding(dp(8), 0, dp(8), 0);
        top.addView(status, new LinearLayout.LayoutParams(0, dp(36), 1f));
        TextView other = key(c, "⌨", KEY_SPECIAL, v -> {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showInputMethodPicker();
        });
        top.addView(other, lp(0.18f, 36));
        root.addView(top);

        root.addView(charRow(c, "1234567890"));
        if (!symbols) {
            root.addView(charRow(c, "qwertyuiop"));
            LinearLayout r3 = charRow(c, "asdfghjkl");
            r3.setPadding(dp(14), 0, dp(14), 0);
            root.addView(r3);
            LinearLayout r4 = row(c);
            r4.addView(key(c, caps ? "⇪" : "⇧", shift || caps ? KEY_ACCENT : KEY_SPECIAL, v -> {
                long now = SystemClock.uptimeMillis();
                if (shift && !caps && now - lastShiftTap < 400) caps = true;        // dwuklik: stałe wielkie litery
                else if (caps) { caps = false; shift = false; }
                else shift = !shift;
                lastShiftTap = now;
                setInputView(buildKeyboard());
            }), lp(1.5f, 50));
            for (char ch : "zxcvbnm".toCharArray()) r4.addView(charKey(c, ch), lp(1f, 50));
            r4.addView(deleteKey(c), lp(1.5f, 50));
            root.addView(r4);
        } else {
            root.addView(charRow(c, "@#*_:;+=()"));
            root.addView(charRow(c, "&%$!?'\"<>,"));
            LinearLayout r4 = row(c);
            for (char ch : "[]{}\\|~^".toCharArray()) r4.addView(charKey(c, ch), lp(1f, 50));
            r4.addView(deleteKey(c), lp(1.5f, 50));
            root.addView(r4);
        }

        LinearLayout r5 = row(c);
        r5.addView(key(c, symbols ? "abc" : "?123", symbols ? KEY_ACCENT : KEY_SPECIAL, v -> { symbols = !symbols; setInputView(buildKeyboard()); }), lp(1.4f, 50));
        r5.addView(charKey(c, '-'), lp(0.9f, 50));
        r5.addView(charKey(c, '/'), lp(0.9f, 50));
        TextView space = key(c, "spacja", KEY, v -> type(" "));
        space.setTextSize(14);
        r5.addView(space, lp(3.2f, 50));
        r5.addView(charKey(c, '.'), lp(0.9f, 50));
        r5.addView(key(c, "⏎", KEY_ACCENT, v -> sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)), lp(1.6f, 50));
        root.addView(r5);

        // dymek nad palcem: pokazuje wciśnięty znak
        preview = new TextView(c);
        preview.setTextColor(Color.rgb(0x0b, 0x14, 0x22));
        preview.setTextSize(30);
        preview.setTypeface(Typeface.DEFAULT_BOLD);
        preview.setGravity(Gravity.CENTER);
        GradientDrawable pb = new GradientDrawable();
        pb.setColor(Color.WHITE);
        pb.setCornerRadius(dp(10));
        pb.setStroke(dp(2), KEY_ACCENT);
        preview.setBackground(pb);
        preview.setElevation(dp(8));
        preview.setVisibility(View.INVISIBLE);
        frame.addView(preview, new FrameLayout.LayoutParams(dp(58), dp(70)));
        return frame;
    }

    private LinearLayout charRow(Context c, String chars) {
        LinearLayout r = row(c);
        for (char ch : chars.toCharArray()) r.addView(charKey(c, ch), lp(1f, 50));
        return r;
    }

    private String shown(char ch) {
        String s = String.valueOf(ch);
        return (shift || caps) ? s.toUpperCase(new Locale("pl")) : s;
    }

    private TextView charKey(Context c, char ch) {
        String label = shown(ch);
        Character pl = symbols ? null : PL.get(ch);
        TextView t = key(c, label, KEY, v -> {
            type(shown(ch));
            if (shift && !caps) { shift = false; setInputView(buildKeyboard()); }
        });
        t.setTextSize(21);
        if (pl != null) {                                        // mała podpowiedź polskiej litery w rogu
            t.setText(Html.fromHtml(esc(label) + "<sup><small><small><font color='#9fc8ff'>" + esc(shown(pl)) + "</font></small></small></sup>",
                    Html.FROM_HTML_MODE_LEGACY));
            t.setOnLongClickListener(v -> {
                String s = shown(pl);
                showPreview(v, s);
                type(s);
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                if (shift && !caps) { shift = false; setInputView(buildKeyboard()); }
                return true;
            });
        }
        t.setOnTouchListener((v, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_DOWN) showPreview(v, shown(ch));
            else if (ev.getAction() == MotionEvent.ACTION_UP || ev.getAction() == MotionEvent.ACTION_CANCEL) main.postDelayed(hidePreview, 90);
            return false;                                         // kliknięcie i przytrzymanie obsługują listenery
        });
        return t;
    }

    private static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }

    private void showPreview(View key, String s) {
        if (preview == null || frame == null) return;
        main.removeCallbacks(hidePreview);
        preview.setText(s);
        int[] k = new int[2], f = new int[2];
        key.getLocationInWindow(k);
        frame.getLocationInWindow(f);
        int w = Math.max(dp(58), Math.round(key.getWidth() * 1.25f)), h = dp(70);
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) preview.getLayoutParams();
        if (p.width != w) { p.width = w; preview.setLayoutParams(p); }
        float x = k[0] - f[0] + (key.getWidth() - w) / 2f;
        x = Math.max(0, Math.min(x, frame.getWidth() - w));
        float y = k[1] - f[1] - h + dp(4);
        preview.setTranslationX(x);
        preview.setTranslationY(Math.max(0, y));
        preview.setVisibility(View.VISIBLE);
    }

    private TextView deleteKey(Context c) {
        TextView del = key(c, "⌫", KEY_SPECIAL, v -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL));
        repeatOnHold(del, () -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL));
        return del;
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

    private LinearLayout.LayoutParams lp(float w, int heightDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(heightDp), w);
        p.setMargins(dp(2), dp(3), dp(2), dp(3));
        return p;
    }

    /** Klawisz z cieniem pod spodem; wciśnięty — jasny, żeby było widać, co się kliknęło. */
    private Drawable keyBg(int color) {
        GradientDrawable shadow = new GradientDrawable();
        shadow.setColor(SHADOW);
        shadow.setCornerRadius(dp(7));
        GradientDrawable face = new GradientDrawable();
        face.setColor(color);
        face.setCornerRadius(dp(7));
        LayerDrawable normal = new LayerDrawable(new Drawable[]{shadow, face});
        normal.setLayerInset(1, 0, 0, 0, dp(2));
        GradientDrawable pressed = new GradientDrawable();
        pressed.setColor(KEY_PRESSED);
        pressed.setCornerRadius(dp(7));
        LayerDrawable down = new LayerDrawable(new Drawable[]{pressed});
        down.setLayerInset(0, 0, dp(2), 0, 0);
        StateListDrawable st = new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_pressed}, down);
        st.addState(new int[]{}, normal);
        return st;
    }

    private TextView key(Context c, String label, int color, View.OnClickListener click) {
        TextView t = new TextView(c);
        t.setText(label);
        t.setTextColor(Color.WHITE);
        t.setTextSize(label.length() > 2 ? 15 : 20);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setClickable(true);
        t.setBackground(keyBg(color));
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
            return false;
        });
    }
}
