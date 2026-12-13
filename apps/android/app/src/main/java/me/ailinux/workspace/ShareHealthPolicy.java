package me.ailinux.workspace;

/** Local observation and periodic refresh; never an authorization decision. */
final class ShareHealthPolicy {
    static final long INTERVAL_MS=300000L;
    private long lastDiagnostic=-1L;
    private long lastAnnouncement=-1L;
    boolean diagnosticDue(long now){
        if(!due(lastDiagnostic,now))return false;
        lastDiagnostic=now;
        return true;
    }
    void announced(long now){lastAnnouncement=now;}
    boolean reannounceDue(long now,boolean resumed,boolean attached,boolean acknowledged,boolean display){
        return resumed&&attached&&acknowledged&&display&&lastAnnouncement>=0&&due(lastAnnouncement,now);
    }
    private static boolean due(long previous,long now){return previous<0||(now>=previous&&now-previous>=INTERVAL_MS);}
}
