package me.ailinux.workspace;

/** Non-secret UI state. Only a current server registration ACK enables copy. */
final class ShareIdPresentation {
    private enum Phase { NONE, GENERATING, CHECKING, READY, CONSUMED, INVALID, UNCONFIRMED }
    private Phase phase=Phase.NONE;
    synchronized void generating(){phase=Phase.GENERATING;}
    synchronized void checking(){phase=Phase.CHECKING;}
    synchronized void ready(){phase=Phase.READY;}
    synchronized void consumed(){phase=Phase.CONSUMED;}
    synchronized void invalid(){phase=Phase.INVALID;}
    synchronized void unconfirmed(){phase=Phase.UNCONFIRMED;}
    synchronized void reset(){phase=Phase.NONE;}
    synchronized boolean pending(){return phase==Phase.GENERATING||phase==Phase.CHECKING;}
    static long remainingSeconds(long deadline,long now){return deadline<=0?-1:Math.max(0,(deadline-now+999L)/1000L);}
    private boolean expired(long deadline,long now){return deadline>0&&now>=deadline;}
    synchronized String visible(String candidate,long deadline,long now){
        return phase==Phase.READY&&!expired(deadline,now)&&candidate!=null?candidate:"";
    }
    synchronized String label(boolean pair,boolean resume,long deadline,long now){
        if(phase==Phase.CONSUMED||(!pair&&resume&&phase!=Phase.INVALID&&phase!=Phase.UNCONFIRMED))
            return "Share ID consumed · existing lease saved";
        if(phase==Phase.INVALID||(pair&&expired(deadline,now)))
            return "Share ID invalid or expired · generate a new ID";
        if(phase==Phase.READY&&pair&&resume)return "Share ID fresh · server-confirmed · one-time use";
        if(phase==Phase.GENERATING)return "Generating one-time Share ID…";
        if(phase==Phase.CHECKING)return "Registering or verifying Share ID…";
        if(phase==Phase.UNCONFIRMED||pair)return "Share ID not verified · reconnect existing share";
        return "No Share ID · generate a new ID";
    }
}
