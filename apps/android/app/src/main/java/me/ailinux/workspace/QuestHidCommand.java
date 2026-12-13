package me.ailinux.workspace;

import java.util.Locale;

/** Pure, bounded HID input policy. No caller-supplied descriptors or shell strings. */
final class QuestHidCommand {
    static final int MAX_MOVE = 508;
    static final int MAX_WHEEL = 12;

    private QuestHidCommand() { }

    static void validateMove(int x, int y) {
        if (x < -MAX_MOVE || x > MAX_MOVE || y < -MAX_MOVE || y > MAX_MOVE)
            throw new IllegalArgumentException("Relative HID move must be within +/-508");
    }

    static void validateScroll(int y) {
        if (y < -MAX_WHEEL || y > MAX_WHEEL)
            throw new IllegalArgumentException("HID scroll must be within +/-12 wheel detents");
    }

    static int button(String name) {
        switch (name.toLowerCase(Locale.ROOT)) {
            case "left": return 1;
            case "right": return 2;
            case "middle": return 4;
            default: throw new IllegalArgumentException("Unsupported HID mouse button");
        }
    }

    static void validateClick(int button, int count) {
        if ((button != 1 && button != 2 && button != 4) || count < 1 || count > 2)
            throw new IllegalArgumentException("Unsupported HID click");
    }

    static void validateKey(int usage, int modifiers) {
        if (!((usage >= 4 && usage <= 0x2c) || (usage >= 0x49 && usage <= 0x52))
                || modifiers < 0 || modifiers > 7)
            throw new IllegalArgumentException("Unsupported HID keyboard usage/modifier");
    }

    static int modifier(String name) {
        switch (name.toLowerCase(Locale.ROOT)) {
            case "ctrl": case "control": return 1;
            case "shift": return 2;
            case "alt": return 4;
            default: return 0;
        }
    }

    static int usage(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        if (key.length() == 1) {
            char c = key.charAt(0);
            if (c >= 'a' && c <= 'z') return 4 + c - 'a';
            if (c >= '1' && c <= '9') return 0x1e + c - '1';
            if (c == '0') return 0x27;
        }
        switch (key) {
            case "enter": case "return": return 0x28;
            case "esc": case "escape": return 0x29;
            case "backspace": return 0x2a;
            case "tab": return 0x2b;
            case "space": case " ": return 0x2c;
            case "insert": return 0x49;
            case "home": return 0x4a;
            case "pageup": return 0x4b;
            case "delete": return 0x4c;
            case "end": return 0x4d;
            case "pagedown": return 0x4e;
            case "right": case "arrowright": return 0x4f;
            case "left": case "arrowleft": return 0x50;
            case "down": case "arrowdown": return 0x51;
            case "up": case "arrowup": return 0x52;
            default: throw new IllegalArgumentException("Unsupported HID key");
        }
    }

    static int[] chord(String[] keys) {
        if (keys == null || keys.length < 1 || keys.length > 4)
            throw new IllegalArgumentException("Supply one key and optional Ctrl/Shift/Alt");
        int usage = 0, mods = 0;
        for (String key : keys) {
            if (key == null) throw new IllegalArgumentException("Invalid HID key");
            int mod = modifier(key);
            if (mod != 0) {
                if ((mods & mod) != 0) throw new IllegalArgumentException("Duplicate modifier");
                mods |= mod;
            } else {
                if (usage != 0) throw new IllegalArgumentException("Only one non-modifier key supported");
                usage = usage(key);
            }
        }
        validateKey(usage, mods);
        return new int[]{usage, mods};
    }

    static int chunk(int n) { return Math.max(-127, Math.min(127, n)); }

    static int[] mouseReport(int button, int x, int y, int wheel) {
        if ((button & ~7) != 0 || x != chunk(x) || y != chunk(y) || wheel != chunk(wheel))
            throw new IllegalArgumentException("Invalid HID report");
        return new int[]{button, x & 255, y & 255, wheel & 255};
    }

    static int[] keyboardReport(int usage, int modifiers) {
        if (usage != 0 || modifiers != 0) validateKey(usage, modifiers);
        return new int[]{modifiers, 0, usage, 0, 0, 0, 0, 0};
    }
}
