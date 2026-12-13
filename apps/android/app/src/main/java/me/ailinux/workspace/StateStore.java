package me.ailinux.workspace;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.util.Locale;
import java.util.UUID;

final class StateStore {
    private static final String PREFS = "workspace_state";
    // MediaProjection consent cannot be persisted/replayed across process death.
    private static volatile boolean screenObserveSession = false;
    private static volatile boolean screenActivationPending = false;
    private static final ShareIdPresentation shareId = new ShareIdPresentation();
    private final SharedPreferences prefs;
    private final SecureCredentialStore credentials;
    StateStore(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        credentials = new SecureCredentialStore(context);
        migrateLegacyCredentials();
    }
    boolean setTree(Uri uri) {
        String next = uri == null ? "" : uri.toString();
        String previous = prefs.getString("tree_uri", "");
        boolean changed = !next.equals(previous);
        prefs.edit().putString("tree_uri", next).apply();
        return changed;
    }
    Uri tree() { String v = prefs.getString("tree_uri", ""); return v == null || v.isEmpty() ? null : Uri.parse(v); }
    void setMode(String mode) { prefs.edit().putString("mode", "write".equals(mode) ? "write" : "read_only").apply(); }
    String mode() { return prefs.getString("mode", "read_only"); }
    void setPairCode(String code) {
        String next = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        // A pending Join ID and its durable resume credential can coexist.
        // Re-displaying/importing the same ID must not discard that credential.
        if (next.equals(pairCode())) return;
        credentials.replace("pair_code", next, next.isEmpty() ? null : "resume_token");
        prefs.edit().remove("pair_deadline_ms").apply();
        shareId.saved(android.os.SystemClock.elapsedRealtime());
    }
    String pairCode() { return credentials.get("pair_code"); }
    void clearPairCode() { credentials.remove("pair_code"); }
    String visiblePairCode() {
        String[] snapshot=credentials.pairingSnapshot();
        return shareId.visible(SharePairingLifecycle.visibleCode(snapshot[0],snapshot[1]),
                prefs.getLong("pair_deadline_ms",0), System.currentTimeMillis());
    }
    void recordPairDeadline(long ttlSeconds) {
        long ttl=Math.max(0,Math.min(900L,ttlSeconds));
        prefs.edit().putLong("pair_deadline_ms",System.currentTimeMillis()+ttl*1000L).apply();
    }
    void markPairGenerating() { shareId.generating(android.os.SystemClock.elapsedRealtime()); }
    void markPairChecking() { if(!pairCode().isEmpty())shareId.checking(android.os.SystemClock.elapsedRealtime()); }
    void markPairReady() { shareId.ready(); }
    void markPairConsumed() { shareId.consumed();prefs.edit().remove("pair_deadline_ms").apply(); }
    void markPairInvalid() { shareId.invalid(); }
    void markPairUnconfirmed() { shareId.unconfirmed(); }
    boolean pairGenerationPending() { return shareId.pending(); }
    String pairProgressHint() { return shareId.progressHint(android.os.SystemClock.elapsedRealtime()); }
    long pairRemainingSeconds() {
        long deadline=prefs.getLong("pair_deadline_ms",0);
        return ShareIdPresentation.remainingSeconds(deadline,System.currentTimeMillis());
    }
    String pairStatusLabel() {
        String[] snapshot=credentials.pairingSnapshot();
        return shareId.label(!snapshot[0].isEmpty(),!snapshot[1].isEmpty(),
                prefs.getLong("pair_deadline_ms",0),System.currentTimeMillis());
    }
    boolean hasCredentials() {
        String[] snapshot=credentials.pairingSnapshot();
        return !snapshot[0].isEmpty() || !snapshot[1].isEmpty();
    }
    boolean hasStoredCredentials() {
        return credentials.hasPairingMaterial()
                || !prefs.getString("pair_code", "").isEmpty()
                || !prefs.getString("resume_token", "").isEmpty();
    }
    void setResumeToken(String token) { credentials.put("resume_token", token == null ? "" : token); }
    void setResumeCredential(String token) {
        String value = token == null ? "" : token;
        credentials.replace("resume_token", value, "pair_code");
    }
    String resumeToken() { return credentials.get("resume_token"); }
    void clearResumeToken() { credentials.remove("resume_token"); }
    String machineId() {
        String value = prefs.getString("machine_id", "");
        if (value != null && !value.isEmpty()) return value;
        value = "android-" + UUID.randomUUID().toString();
        prefs.edit().putString("machine_id", value).commit();
        return value;
    }
    void setShellReleased(boolean released) { prefs.edit().putBoolean("shell_released", released).apply(); }
    boolean shellReleased() { return prefs.getBoolean("shell_released", false); }
    void setResourceAdvertise(boolean enabled) { prefs.edit().putBoolean("resource_advertise", enabled).apply(); }
    boolean resourceAdvertise() { return prefs.getBoolean("resource_advertise", false); }
    void setRemoteCompute(boolean enabled) { prefs.edit().putBoolean("remote_compute", enabled).apply(); }
    boolean remoteCompute() { return prefs.getBoolean("remote_compute", false); }
    void setScreenObserve(boolean enabled) { screenObserveSession = enabled; }
    boolean screenObserve() { return screenObserveSession; }
    void setScreenActivationPending(boolean pending) { screenActivationPending = pending; }
    boolean screenActivationPending() { return screenActivationPending; }
    void setScreenObserveWanted(boolean enabled) { prefs.edit().putBoolean("screen_observe_wanted", enabled).apply(); }
    boolean screenObserveWanted() { return prefs.getBoolean("screen_observe_wanted", false); }
    void setClipboardRead(boolean enabled) { prefs.edit().putBoolean("clipboard_read", enabled).apply(); }
    boolean clipboardRead() { return prefs.getBoolean("clipboard_read", false); }
    void setClipboardWrite(boolean enabled) { prefs.edit().putBoolean("clipboard_write", enabled).apply(); }
    boolean clipboardWrite() { return prefs.getBoolean("clipboard_write", false); }
    void setComputerControl(boolean enabled) { prefs.edit().putBoolean("computer_control", enabled).apply(); }
    boolean computerControl() { return prefs.getBoolean("computer_control", false); }
    void setExecutorWanted(boolean enabled) { prefs.edit().putBoolean("executor_wanted", enabled).apply(); }
    boolean executorWanted() { return prefs.getBoolean("executor_wanted", false); }
    void setVisibility(String visibility) {
        String value = "public".equals(visibility) || "unlisted".equals(visibility) ? visibility : "private";
        prefs.edit().putString("visibility", value).apply();
    }
    String visibility() { return prefs.getString("visibility", "private"); }
    void clearCredentials() { credentials.clear();shareId.reset();prefs.edit().remove("pair_deadline_ms").apply(); }

    private void migrateLegacyCredentials() {
        String legacyPair = prefs.getString("pair_code", "");
        String legacyResume = prefs.getString("resume_token", "");
        boolean pairPresent = legacyPair != null && !legacyPair.isEmpty();
        boolean resumePresent = legacyResume != null && !legacyResume.isEmpty();
        if (!pairPresent && !resumePresent) return;
        try {
            if (resumePresent) {
                credentials.replace("resume_token", legacyResume, "pair_code");
            } else {
                credentials.replace("pair_code", legacyPair.trim().toUpperCase(Locale.ROOT), "resume_token");
            }
            // Delete plaintext only after the encrypted write has committed.
            if (!prefs.edit().remove("pair_code").remove("resume_token").commit()) {
                throw new IllegalStateException("legacy credential cleanup failed");
            }
        } catch (RuntimeException ignored) {
            // Fail closed: legacy plaintext is never returned as a fallback. A later
            // process start can retry migration if the keystore becomes available.
        }
    }
}
