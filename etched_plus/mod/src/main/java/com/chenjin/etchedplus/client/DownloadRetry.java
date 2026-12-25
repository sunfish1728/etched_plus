package com.chenjin.etchedplus.client;

import java.util.Set;

/** Which failed downloads are worth another request, and how long to wait first. */
final class DownloadRetry {
    static final int MAX = 2;
    // Failure texts of Network (server) and ClientAudio/DownloadWindow (local). A deleted song is not here.
    private static final Set<String> TEMPORARY = Set.of("Audio server busy", "Too many audio requests",
            "Cannot open audio file", "Audio transfer failed", "Audio download timed out",
            "Audio receive backlog", "Audio queue full");

    private DownloadRetry() {}

    static boolean allowed(int retries, Exception reason) {
        return retries < MAX && reason.getMessage() != null && TEMPORARY.contains(reason.getMessage());
    }

    /** 2-3 s, then 6-9 s. The random part keeps players from asking a busy server at the same moment. */
    static long pauseMillis(int retries, double random) {
        long base = retries == 0 ? 2000 : 6000;
        return base + (long)(base * random / 2);
    }
}
