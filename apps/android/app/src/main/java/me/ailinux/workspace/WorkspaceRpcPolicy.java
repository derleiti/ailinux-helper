package me.ailinux.workspace;

import java.util.Locale;

/** Unknown or authorization-related protocol failures stay fail-closed. */
final class WorkspaceRpcPolicy {
    private WorkspaceRpcPolicy() { }

    static boolean nonFatalRequestError(boolean acknowledged, String version,
                                        boolean hasId, String method, int code, String message) {
        if (!acknowledged || !"2.0".equals(version) || !hasId || !"".equals(method))
            return false;
        if (code != -32601 && code != -32602 && code != -32603) return false;
        String normalized = message == null ? "" : message.toLowerCase(Locale.ROOT);
        for (String marker : new String[]{"credential", "pair", "lease", "auth",
                "token", "permission", "revok", "detach", "forbidden", "denied", "session"})
            if (normalized.contains(marker)) return false;
        return true;
    }
}
