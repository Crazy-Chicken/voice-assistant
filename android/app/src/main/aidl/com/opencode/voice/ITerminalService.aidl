package com.opencode.voice;

import com.opencode.voice.ITerminalCallback;

interface ITerminalService {
    void startSession(String cwd, ITerminalCallback callback) = 1;
    void execute(String command, int timeoutMs, int maxBytes) = 2;
    void cancel() = 3;
    void close() = 4;
    void runOnce(String command, String cwd, int timeoutMs, int maxBytes,
                 ITerminalCallback callback) = 5;
    void destroy() = 16777114;
}
