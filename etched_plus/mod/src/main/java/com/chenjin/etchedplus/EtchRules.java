package com.chenjin.etchedplus;

public final class EtchRules {
    public enum Stage { IDLE, RESOLVING, QUEUED, DOWNLOADING, VERIFYING, READY, FAILED }
    public enum Source { YOUTUBE, BILIBILI, UPLOAD, ETCHED_NATIVE }
    // Only the URL owns the lookup. Inputs belong to the short-lived result supplier.
    public static final class Lookup<T> {
        private final String url;
        private int percent=-1;
        private boolean done,refresh;
        private T data;
        public Lookup(String url) { this.url=url; }
        public boolean onSetup(String input) {
            if (!url.equals(input)) return false;
            // Even an equivalent replacement stack may have emptied the captured one.
            refresh=true;
            return true;
        }
        public boolean refreshResult() { return refresh; }
        void retry() { percent=-1; }
        public boolean advance(int value) {
            if (value<=percent) return false;
            percent=value;
            return true;
        }
        public void finish(T value) { data=value; done=true; }
        public boolean done() { return done; }
        public T data() { return data; }
    }
    static boolean keep(Stage stage,long elapsed,boolean inputs) {
        return inputs && switch (stage) {
            case RESOLVING, QUEUED, DOWNLOADING, VERIFYING -> true;
            case READY -> elapsed>=0 && elapsed<=2_000_000_000L;
            default -> false;
        };
    }
    enum Wait { HOLD, START, REFUND }
    static Wait decide(boolean loaded,boolean intact,boolean connected,Stage stage) {
        if (!connected || !intact || stage==Stage.FAILED) return Wait.REFUND;
        return loaded && stage==Stage.READY ? Wait.START : Wait.HOLD;
    }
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
