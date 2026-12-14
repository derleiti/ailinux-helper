package me.ailinux.workspace;

/** Local prerequisites only; no permission can be established by this class. */
final class QuestHidReadiness {
    private QuestHidReadiness() {}
    static String blocker(boolean transport,boolean executor,boolean vision,
                          boolean shell,boolean interactive,boolean unlocked) {
        if(!executor||!transport)return "Pair or resume the intended AI; wait for its connection ACK.";
        if(!vision)return "Enable Live Vision with the system capture dialog.";
        if(!shell)return "Start Shizuku and authorize the Helper (ADB shell identity).";
        if(!interactive||!unlocked)return "Keep the headset awake and unlocked.";
        return "";
    }
}
