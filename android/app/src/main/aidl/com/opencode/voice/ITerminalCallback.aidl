package com.opencode.voice;

oneway interface ITerminalCallback {
    void onOutput(String stream, String chunk) = 1;
    void onExit(int exitCode, int durationMs, boolean truncated, String cwd) = 2;
    void onError(String message) = 3;
}
