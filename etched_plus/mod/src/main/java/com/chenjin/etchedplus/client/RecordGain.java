package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.Config;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import java.util.ArrayDeque;

// Record volume: jukebox and music-disc sounds (vanilla and Etched) get the configured multiplier on
// their channel gain. Vanilla note blocks also play in RECORDS, so they are excluded. The instance
// volume, and so the hearing distance, is never changed.
public final class RecordGain {
    // One entry per SoundEngine call in progress on this thread: whether that call's instance is boosted.
    // Booleans only, so an entry left behind by a call that threw before its RETURN keeps no sound alive.
    // Live nesting is shallow (play() may play another sound from a PlaySoundEvent listener); the bound
    // only drops entries that were already left behind.
    private static final int MAX_DEPTH=16;
    private static final ThreadLocal<ArrayDeque<Boolean>> STACK=ThreadLocal.withInitial(ArrayDeque::new);

    private RecordGain() {}

    public static void push(SoundInstance instance) {
        var stack=STACK.get();
        if (stack.size()>=MAX_DEPTH) stack.pollFirst();
        stack.addLast(instance!=null && boosted(instance));
    }

    public static void pop() { STACK.get().pollLast(); }

    // The gain for the instance on top of the stack, scaled when that instance is a boosted record.
    public static float scale(float gain) {
        var stack=STACK.get();
        if (!Config.CLIENT.isLoaded() || !Boolean.TRUE.equals(stack.peekLast())) return gain;
        double scale=Config.RECORD_VOLUME.get();
        return scale==1.0 ? gain : (float)Math.max(0.0,gain*scale);
    }

    public static boolean boosted(SoundInstance instance) {
        return boosted(instance.getSource(),instance.getLocation());
    }

    // RECORDS sounds except note blocks (vanilla note-block sounds are minecraft:block.note_block.*).
    public static boolean boosted(SoundSource source,ResourceLocation id) {
        if (source!=SoundSource.RECORDS) return false;
        return id==null || !id.getPath().startsWith("block.note_block");
    }
}
