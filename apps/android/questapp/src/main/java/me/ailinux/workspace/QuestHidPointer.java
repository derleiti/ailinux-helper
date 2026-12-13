package me.ailinux.workspace;

/** Serialized, bounded mouse hold state. Only the owner service can emit reports. */
final class QuestHidPointer {
    static final long IDLE_MS = 10000L;
    static final long MAX_HOLD_MS = 30000L;

    interface Reports { void send(int[] data) throws Exception; }
    private int held;
    private long started, lastMove;

    int held() { return held; }
    boolean expired(long now) {
        return held != 0 && (now < started || now < lastMove
                || now-started >= MAX_HOLD_MS || now-lastMove >= IDLE_MS);
    }
    void down(int button, long now, Reports out) throws Exception {
        QuestHidCommand.validateClick(button,1);
        if(held!=0) throw new IllegalStateException("A mouse button is already held; release it first");
        held=button;started=lastMove=now;
        out.send(QuestHidCommand.mouseReport(held,0,0,0));
    }
    void move(int dx,int dy,long now,Reports out) throws Exception {
        QuestHidCommand.validateMove(dx,dy);
        if(expired(now)) {
            release(out);
            throw new IllegalStateException("Mouse hold expired; start a new drag");
        }
        int x=dx,y=dy;
        while(x!=0||y!=0) {
            int a=QuestHidCommand.chunk(x),b=QuestHidCommand.chunk(y);
            out.send(QuestHidCommand.mouseReport(held,a,b,0));
            x-=a;y-=b;
        }
        if(held!=0&&(dx!=0||dy!=0))lastMove=now;
    }
    void up(int button,Reports out) throws Exception {
        QuestHidCommand.validateClick(button,1);
        if(held!=0&&held!=button)throw new IllegalArgumentException("Release the held mouse button");
        if(held!=0)release(out);
    }
    void release(Reports out) throws Exception {
        held=0;started=lastMove=0;
        out.send(QuestHidCommand.mouseReport(0,0,0,0));
    }
    void requireReleased() {
        if(held!=0)throw new IllegalStateException("Release the mouse button before another input action");
    }
}
