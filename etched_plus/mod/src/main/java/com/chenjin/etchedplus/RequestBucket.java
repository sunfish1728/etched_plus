package com.chenjin.etchedplus;

final class RequestBucket {
    private double tokens = 8;
    private long last;

    RequestBucket(long now) { last = now; }

    boolean take(long now, int rate) {
        tokens = Math.min(8, tokens + (now-last) * (double)rate / 1_000_000_000);
        last = now;
        if (tokens < 1) return false;
        tokens--;
        return true;
    }
}
