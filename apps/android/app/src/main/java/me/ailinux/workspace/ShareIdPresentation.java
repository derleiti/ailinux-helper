package me.ailinux.workspace;

/** Non-secret UI state. Only a current server registration ACK enables copy. */
final class ShareIdPresentation {
    private enum Phase { NONE, GENERATING, CHECKING, READY, CONSUMED, INVALID, UNCONFIRMED }
    private Phase phase=Phase.NONE;
    private long startedMs=-1L;
    synchronized void generating(long now){startedMs=now;phase=Phase.GENERATING;}
    synchronized void checking(long now){
        if(!pending())startedMs=now;
        phase=Phase.CHECKING;
    }
    synchronized void saved(long now){
        // Importing an ID is not a running registration.
        if(pending())checking(now);else unconfirmed();
    }
    synchronized void ready(){phase=Phase.READY;}
    synchronized void consumed(){phase=Phase.CONSUMED;}
    synchronized void invalid(){phase=Phase.INVALID;}
    synchronized void unconfirmed(){phase=Phase.UNCONFIRMED;}
    synchronized void reset(){phase=Phase.NONE;}
    synchronized boolean pending(){return phase==Phase.GENERATING||phase==Phase.CHECKING;}
    synchronized long elapsedSeconds(long now){
        return pending()&&startedMs>=0?Math.max(0,now-startedMs)/1000L:0L;
    }
    synchronized String progressHint(long now){
        if(!pending())return "";
        long seconds=elapsedSeconds(now);
        return "Elapsed "+seconds+" s · "+(seconds>=15
                ?"Still waiting for the server. You can cancel registration."
                :"Waiting for server confirmation. No Reconnect needed.");
    }
    static long remainingSeconds(long deadline,long now){return deadline<=0?-1:Math.max(0,(deadline-now+999L)/1000L);}
    private boolean expired(long deadline,long now){return deadline>0&&now>=deadline;}
    synchronized String visible(String candidate,long deadline,long now){
        return phase==Phase.READY&&!expired(deadline,now)&&candidate!=null?candidate:"";
    }
    synchronized String label(boolean pair,boolean resume,long deadline,long now){
        if(phase==Phase.GENERATING)return "Generating one-time Share ID…";
        if(phase==Phase.CHECKING)return "Registering or verifying Share ID…";
        if(phase==Phase.CONSUMED||(!pair&&resume&&phase!=Phase.INVALID&&phase!=Phase.UNCONFIRMED))
            return "Share ID consumed · existing lease saved";
        if(phase==Phase.INVALID||(pair&&expired(deadline,now)))
            return "Share ID invalid or expired · generate a new ID";
        if(phase==Phase.READY&&pair&&resume)return "Share ID fresh · server-confirmed · one-time use";
        if(phase==Phase.UNCONFIRMED||pair)return "Share ID not verified · reconnect existing share";
        return "No Share ID · generate a new ID";
    }
}
