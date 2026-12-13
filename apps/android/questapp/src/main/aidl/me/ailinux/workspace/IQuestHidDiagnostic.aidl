package me.ailinux.workspace;

// Fixed diagnostic, no command, path, input-report or arbitrary arguments.
interface IQuestHidDiagnostic {
    void destroy() = 16777114;
    String inspect() = 1;
}
