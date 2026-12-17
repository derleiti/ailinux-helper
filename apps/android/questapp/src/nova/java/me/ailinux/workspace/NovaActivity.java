package me.ailinux.workspace;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import static me.ailinux.workspace.NovaSession.Phase.*;

public final class NovaActivity extends Activity {
    private final NovaSession session = new NovaSession();
    private final NovaProbe probe = new NovaProbe();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable interlock = () -> halt("Helper aktiv · Test beendet");
    private NovaAudio audio;
    private NovaHost host;
    private TextView status, preview, capability;
    private LinearLayout keyboard;
    private Button speak, end, reset, discard, manual, check;
    private boolean resumed, pendingPermission, upper;
    private long started;
    private String draft = "";
    private int cursor;
    private ConnectivityManager networks;
    private boolean watching;
    private final ConnectivityManager.NetworkCallback network = new ConnectivityManager.NetworkCallback() {
        @Override public void onAvailable(Network n) {
            if (resumed) halt("Netzwerk erkannt · offline gehen");
        }
    };

    private boolean isolated() {
        return resumed && hasWindowFocus() && watching && host.isolated(networks.getAllNetworks().length != 0);
    }

    private boolean safe() {
        if (isolated()) return true;
        halt(host.blocked(networks.getAllNetworks().length != 0));
        return false;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        host = new NovaHost(this);
        networks = getSystemService(ConnectivityManager.class);
        LinearLayout root = column();
        root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        root.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        if (Build.VERSION.SDK_INT >= 30) root.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
        root.setBackgroundColor(Color.rgb(12, 21, 33));
        root.setPadding(16, 12, 16, 12);
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets edges = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(16 + edges.left, 12 + edges.top, 16 + edges.right, 12 + edges.bottom);
                return insets;
            });
        }
        label(root, host.headset ? "Nova · Quest · Vosk DE · 15 s" : "Nova · Vosk DE · 15 s");
        status = label(root, "Bereit");
        status.setMaxLines(6);
        LinearLayout controls = row(root);
        speak = button(controls, "Sprechen", this::start);
        end = button(controls, "Beenden", this::finishSpeech);

        button(controls, "NOT-STOPP", () -> halt("Gestoppt")).setBackgroundColor(Color.rgb(164, 33, 39));
        ScrollView scroll = new ScrollView(this);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout body = column();
        scroll.addView(body);
        LinearLayout second = row(body);
        discard = button(second, "Verwerfen", () -> clear(false, "Verworfen · bereit"));
        reset = button(second, "Aktivieren", () -> {
            if (safe()) { session.reset(); render("Bereit · Sprechen drücken"); }
        });
        manual = button(second, "Text eingeben", () -> {
            if (safe() && session.phase == READY) {
                probe.close();
                session.phase = PREVIEW;
                render("Lokale Eingabe");
            }
        });
        preview = label(body, "");
        preview.setSaveEnabled(false);
        preview.setTextIsSelectable(false);
        keyboard = column();
        body.addView(keyboard);
        for (String keys : new String[]{"qwertzuiop","asdfghjkl","yxcvbnmüöä","1234567890","ß.,?!"}) {
            LinearLayout line = row(keyboard);
            for (char c : keys.toCharArray()) button(line, String.valueOf(c), () ->
                    insert(String.valueOf(upper ? Character.toUpperCase(c) : c)));
        }
        LinearLayout edits = row(keyboard);
        button(edits, "Aa", () -> { upper = !upper; showDraft(); });
        button(edits, "Leerzeichen", () -> insert(" "));
        button(edits, "←", () -> { cursor = Math.max(0, cursor - 1); showDraft(); });
        button(edits, "→", () -> { cursor = Math.min(draft.length(), cursor + 1); showDraft(); });
        button(edits, "⌫", () -> {
            if (cursor > 0) {
                draft = draft.substring(0, cursor - 1) + draft.substring(cursor);
                cursor--;
            }
            showDraft();
        });
        capability = label(body, "Android API " + Build.VERSION.SDK_INT + (host.headset ? " · Horizon-Version prüfen" : " · Lokales Offline-Panel"));
        check = button(row(body), "Horizon ≥ v210 bestätigt · lokale Sprachen prüfen", () -> {
            if (session.phase == READY && safe()) {
                capability.setText("Lokale Prüfung …");
                probe.check(this, capability::setText);
            }
        });
        if (!host.headset) check.setVisibility(View.GONE);
        button(row(body), "Schließen", () -> { halt("Geschlossen"); finish(); });
        setContentView(root);
        render("Bereit · offline · keine Übertragung");
    }

    private void insert(String value) {
        if (draft.length() >= 512) return;
        draft = draft.substring(0, cursor) + value + draft.substring(cursor);
        cursor += value.length();
        upper = false;
        showDraft();
    }

    private void showDraft() {
        preview.setText((upper ? "⇧ " : "") + draft.substring(0, cursor) + "│" + draft.substring(cursor));
    }

    private void start() {
        if (!safe() || pendingPermission || !session.start(true, isolated())) return;
        probe.close();
        long token = session.id;
        if (!getPackageManager().hasSystemFeature(PackageManager.FEATURE_MICROPHONE)) {
            fail(token, "Kein Mikrofon · Text eingeben nach Aktivierung");
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            session.cancel(false);
            pendingPermission = true;
            render("Mikrofon nur für diesen lokalen Test erlauben");
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 72);
            return;
        }
        render("Modell wird lokal geprüft und geladen …");
        audio = new NovaAudio();
        audio.launch(getApplicationContext(), new NovaAudio.Events() {
            public void live(long time) { main.post(() -> {
                if (session.listening(token) && safe()) {
                    started = time;
                    render("Aufnahme · 15 s · MIC 16 kHz Mono");
                }
            }); }
            public void limit() { main.post(() -> { if (session.id == token) finishSpeech(); }); }
            public void done(String text, long lastVoice) { main.post(() -> {
                if (session.id != token || !safe()) return;
                if (session.phase == LISTENING) finishSpeech();
                if (text.isEmpty()) { fail(token, "Keine Sprache erkannt · erneut aktivieren"); return; }
                if (!session.result(token)) return;
                draft = text;
                cursor = draft.length();
                showDraft();
                render("Vorschau · lokal bearbeiten oder verwerfen");
                // Frame commit is closer to visible output than recognition completion.
                if (lastVoice >= 0 && preview.isHardwareAccelerated()) {
                    preview.getViewTreeObserver().registerFrameCommitCallback(() -> {
                        if (session.id == token && session.phase == PREVIEW) {
                            long ms = SystemClock.elapsedRealtime() - lastVoice;
                            status.setText("Vorschau · Sprachende geschätzt bis Bildübergabe " + ms + " ms");
                        }
                    });
                    preview.invalidate();
                }
            }); }
            public void error(String hint) { main.post(() -> fail(token, hint)); }
        });
    }
    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        if (code != 72 || !pendingPermission) return;
        pendingPermission = false;
        halt(results.length == 1 && results[0] == PackageManager.PERMISSION_GRANTED
                ? "Freigegeben · aktivieren und erneut Sprechen drücken"
                : "Mikrofon gesperrt · Berechtigung prüfen oder Text eingeben");
    }

    private void fail(long token, String hint) {
        if (session.fail(token)) render(hint);
    }

    private void finishSpeech() {
        if (!session.finish()) return;
        audio.stop(false);
        render("Lokale Verarbeitung …");
    }

    private void halt(String message) { clear(true, message); }

    private void clear(boolean emergency, String message) {
        session.cancel(emergency);
        if (audio != null) audio.stop(true);
        audio = null;
        probe.close();
        draft = "";
        cursor = 0;
        upper = false;
        preview.setText("");
        render(message);
    }

    private void render(String message) {
        status.setText(message);
        boolean ready = session.phase == READY && !pendingPermission;
        speak.setEnabled(ready);
        manual.setEnabled(ready);
        check.setEnabled(ready);
        end.setEnabled(session.phase == LISTENING);
        reset.setEnabled(!pendingPermission && (session.phase == STOPPED || session.phase == ERROR));
        discard.setEnabled(session.id != 0 || session.phase == PREVIEW);
        keyboard.setVisibility(session.phase == PREVIEW ? View.VISIBLE : View.GONE);
    }

    private final Runnable tick = new Runnable() {
        public void run() {
            if (!resumed) return;
            if (session.phase != STOPPED && hasWindowFocus() && safe() && session.phase == LISTENING) {
                long left = started + NovaAudio.LIMIT - SystemClock.elapsedRealtime();
                if (left <= 0) finishSpeech();
                else status.setText("Aufnahme · " + ((left + 999) / 1000) + " s · MIC 16 kHz Mono");
            }
            main.postDelayed(this, 250);
        }
    };

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        host.enter(interlock);
        if (Build.VERSION.SDK_INT < 30) {
            halt("Datenschutzprüfung erfordert Android API 30");
            return;
        }
        try {
            networks.registerNetworkCallback(new NetworkRequest.Builder().clearCapabilities().build(), network, main);
            watching = true;
        } catch (RuntimeException unavailable) { halt("Netzwerkprüfung nicht verfügbar"); }
        main.post(tick);
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus && status != null) halt("Fokus verloren · neu aktivieren");
    }

    @Override protected void onPause() {
        resumed = false;
        halt("Pausiert · neu aktivieren");
        main.removeCallbacks(tick);
        if (watching) networks.unregisterNetworkCallback(network);
        watching = false;
        host.leave(interlock);
        super.onPause();
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout l = new LinearLayout(this);
        parent.addView(l);
        return l;
    }

    private TextView label(LinearLayout parent, String value) {
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(20);
        v.setTextColor(Color.WHITE);
        v.setPadding(8, 8, 8, 8);
        parent.addView(v);
        return v;
    }

    private Button button(LinearLayout parent, String title, Runnable action) {
        Button b = new Button(this);
        b.setText(title);
        b.setTextSize(16);
        b.setAutoSizeTextTypeUniformWithConfiguration(11, 16, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        b.setAllCaps(false);
        b.setMinHeight((int) (56 * getResources().getDisplayMetrics().density));
        b.setPadding(2, 2, 2, 2);
        b.setFilterTouchesWhenObscured(true);
        b.setOnClickListener(v -> action.run());
        parent.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
        return b;
    }
}
