package com.chenjin.etchedplus;

public final class EtchRules {
    public enum Stage { IDLE, RESOLVING, QUEUED, DOWNLOADING, VERIFYING, READY, FAILED }
    public enum Source { YOUTUBE, BILIBILI, UPLOAD, ETCHED_NATIVE }
    enum Outcome { RUNNING, FINISH, REFUND }
    static Outcome scan(boolean loaded,java.util.function.BooleanSupplier table,long now,JobData job) {
        return loaded ? outcome(table.getAsBoolean(),now,job.start(),job.ticks()) : Outcome.RUNNING;
    }
    static Outcome outcome(boolean table,long now,long start,int ticks) {
        if (!table) return Outcome.REFUND;
        return now-start >= ticks ? Outcome.FINISH : Outcome.RUNNING;
    }
    static boolean valid(Stage stage,boolean busy,boolean inputs,boolean result,String url,String resolvedFor,
                         String track,String expectedTrack) {
        return stage==Stage.READY && !busy && inputs && result && !track.isBlank()
                && track.equals(expectedTrack) && !url.isBlank() && url.equals(resolvedFor);
    }
    static boolean progressAllowed(Stage stage,Stage next) {
        if (stage==Stage.READY || stage==Stage.FAILED || stage==Stage.IDLE) return false;
        return next.ordinal()>=stage.ordinal() || stage==Stage.QUEUED && next==Stage.RESOLVING;
    }
}
