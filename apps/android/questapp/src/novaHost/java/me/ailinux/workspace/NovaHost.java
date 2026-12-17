package me.ailinux.workspace;

import android.content.Context;

final class NovaHost {
    final boolean headset = true;
    private final Context app;
    private final StateStore grants;

    NovaHost(Context context) {
        app = context;
        grants = new StateStore(context);
    }

    boolean isolated(boolean online) {
        return NovaSession.isolated(online,
                WorkspaceService.isActive() || grants.executorWanted(),
                grants.computerControl() || DeviceControlService.isReady(),
                QuestShizukuSupport.hidReady() || QuestAppRuntime.isGranted(app),
                grants.screenObserve() || grants.screenActivationPending(),
                grants.clipboardRead() || grants.clipboardWrite());
    }

    String blocked(boolean online) { return (online ? "Netzwerk aktiv · " : "") + "Helper, Fernsteuerung, App-Start, Vision und Zwischenablage prüfen"; }
    void enter(Runnable stop) { WorkspaceService.beforeExecutorStart = stop; }
    void leave(Runnable stop) {
        if (WorkspaceService.beforeExecutorStart == stop) WorkspaceService.beforeExecutorStart = null;
    }
}
