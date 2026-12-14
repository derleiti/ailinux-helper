package me.ailinux.workspace;

import java.util.Set;
import java.util.TreeSet;
import java.util.Collections;

/** Quest-only diagnostics; cannot grant input or create a lease. */
final class QuestShareStatus {
    static final long REFRESH_MS = 15000L;
    private Set<String> sent = Collections.emptySet();
    private Set<String> confirmed;
    private boolean attached, pending;
    private long announcedAt = -1L;

    static boolean grantsChanged(boolean access, boolean hid, boolean display, boolean app,
                                 boolean previousAccess, boolean previousHid, boolean previousDisplay, boolean previousApp) {
        return access!=previousAccess || hid!=previousHid || display!=previousDisplay || app!=previousApp;
    }

    synchronized void reset() {
        sent=Collections.emptySet(); confirmed=null; attached=false;
        pending=false; announcedAt=-1L;
    }
    synchronized void sent(Set<String> capabilities, long now) {
        sent=new TreeSet<>(capabilities); confirmed=null;
        pending=true; announcedAt=now;
    }
    synchronized void acknowledged(boolean attached, Set<String> readback) {
        this.attached=attached;
        if(!pending) return;
        pending=false;
        confirmed=readback==null?null:new TreeSet<>(readback);
    }
    synchronized boolean refreshDue(long now, boolean currentLease,
                                    boolean hid, boolean ack) {
        return currentLease && attached && ack && !pending && hid
                && announcedAt>=0 && now>=announcedAt
                && now-announcedAt>=REFRESH_MS;
    }
    synchronized String inputState(boolean locallyReady) {
        if(!locallyReady) return "not locally authorized or ready";
        if(!attached) return "waiting for paired transport";
        if(pending) return "announcement awaiting server ACK";
        if(!sent.contains("computer_input")) return "not announced; refresh pending";
        if(confirmed==null) return "announced and ACKed; lease readback unavailable (verify in AI)";
        return confirmed.contains("computer_input")?"confirmed by server readback"
                :"missing from server readback; retry scheduled";
    }
    synchronized String summary(boolean locallyReady) {
        return "computer_input: "+inputState(locallyReady)
                +"\nLast announced capabilities: "+sent
                +"\nServer capability readback: "+(confirmed==null?"not provided":confirmed);
    }
}
