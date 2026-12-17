package me.ailinux.workspace;

/** Local whisper.cpp bridge. Audio and model never leave the device. */
final class NovaWhisper {
    static { System.loadLibrary("nova-whisper"); }

    private NovaWhisper() { }

    static native boolean init(String modelPath);
    static native String transcribe(float[] pcm16kMono, String initialPrompt);
}
