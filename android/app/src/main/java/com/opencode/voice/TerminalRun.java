package com.opencode.voice;

/** One local terminal command, shown in history. */
public final class TerminalRun {
    public long id;
    public String command = "";
    public String cwd = "";
    public String backend = "shizuku";
    public String status = "";
    public int exitCode;
    public long startedAt;
    public long finishedAt;
    public String outputPreview = "";
}
