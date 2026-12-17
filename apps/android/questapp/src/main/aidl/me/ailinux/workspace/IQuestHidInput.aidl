package me.ailinux.workspace;

// Local, typed, bounded interface. No raw HID reports, arbitrary process or path.
interface IQuestHidInput {
    void destroy() = 16777114;
    void start(String nonce) = 1;
    boolean heartbeat() = 2;
    void move(int dx, int dy) = 3;
    void click(int button, int count) = 4;
    void scroll(int detents) = 5;
    void key(int usage, int modifiers) = 6;
    void mouseDown(int button) = 7;
    boolean mouseUp(int button) = 8;
    int heldButtons() = 9;
}
