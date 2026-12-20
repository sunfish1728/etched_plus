package com.chenjin.etchedplus;

import net.minecraft.nbt.CompoundTag;

public final class PressRules {
    public enum State { EMPTY, LOADED, PRESSING, FLASHED }
    enum Addition { ACCEPT, REFUSE, STARTED, FULL }
    static Addition addition(boolean cold,int pumps,int layers,int max) {
        if (pumps>0) return Addition.STARTED;
        if (cold) return Addition.REFUSE;
        return layers>=max?Addition.FULL:Addition.ACCEPT;
    }
    static VinylData.Layer paint(VinylPattern template,VinylPattern material,VinylData data) {
        return new VinylData.Layer(template==null?material:template,data.color(),data.kind().equals("clear"));
    }
    enum Input { HOT, COLD, SHEARS, TAKE, OTHER }
    enum Action { INSERT, REFUSE, STEP, START, WAIT, TAKE, TRIM, HINT, DISABLED }
    static final int DURATION = 50;
    static final String START = "etched_plus:cooling";
    static int duration(int seconds) { return 20 * Math.max(10, Math.min(600, seconds)); }
    static boolean validStart(CompoundTag tag, long now) {
        if (tag == null || !tag.contains(START, net.minecraft.nbt.Tag.TAG_LONG)) return false;
        long value = tag.getLong(START);
        return value >= 0 && value <= now;
    }
    static int left(CompoundTag tag, long now, int seconds) {
        // Read-only for tooltips. Both operands are ordered and nonnegative before subtraction.
        long elapsed = validStart(tag, now) ? now - tag.getLong(START) : 0;
        return (int)Math.max(0, duration(seconds) - elapsed);
    }
    static boolean start(CompoundTag tag, long now) {
        // Give malformed or future timestamps one fresh cooling interval on the server.
        if (validStart(tag, now)) return false;
        tag.putLong(START, now);
        return true;
    }
    static boolean expired(CompoundTag tag,long now,int seconds) { return left(tag,now,seconds)==0; }
    static int seconds(int ticks) { return (ticks+19)/20; }
    static int light(int ticks,int seconds) {
        return (int)Math.ceil(9.0*ticks/duration(seconds));
    }
    static int width(int ticks, int seconds) { return (int)Math.ceil(13.0*ticks/duration(seconds)); }
    static int color(int ticks, int seconds) {
        float t = (float)ticks/duration(seconds);
        return ((int)(100+155*t)<<16) | ((int)(12+133*t)<<8) | 10;
    }
    static boolean done(long start,long now) { return now-start >= DURATION; }
    enum Product { NONE, PUCK, ROUGH, BLANK }
    static Product output(State state,Action action) {
        if (state == State.EMPTY) return Product.NONE;
        if (state == State.FLASHED) return action == Action.TRIM ? Product.BLANK : Product.ROUGH;
        return Product.PUCK;
    }
    static int toolCost(Action action) { return action == Action.TRIM ? 1 : 0; }

    static Action decide(State state, Input input, int pumps, int required, boolean cold, boolean enabled) {
        if (!enabled) return Action.DISABLED;
        if (state == State.PRESSING) return Action.WAIT;
        if (input == Input.TAKE && state != State.EMPTY) return Action.TAKE;
        if (state == State.FLASHED) return input == Input.SHEARS ? Action.TRIM : Action.HINT;
        if (state == State.EMPTY) return switch (input) {
            case HOT -> Action.INSERT;
            case COLD -> Action.REFUSE;
            default -> Action.WAIT;
        };
        if (cold) return Action.REFUSE;
        if (input == Input.HOT || input == Input.COLD) return Action.WAIT;
        return pumps+1 >= required ? Action.START : Action.STEP;
    }
    // When the press is disabled, new work is refused but already stored contents can still be taken or trimmed.
    static Action decideWithRetrieval(State state, Input input, int pumps, int required, boolean cold, boolean enabled) {
        if (!enabled && state != State.EMPTY) {
            if (input == Input.TAKE) return Action.TAKE;
            if (state == State.FLASHED && input == Input.SHEARS) return Action.TRIM;
        }
        return decide(state, input, pumps, required, cold, enabled);
    }
    public static boolean keepRecipe(String id, boolean allow) {
        return allow || !id.equals("etched:blank_music_disc");
    }
}
