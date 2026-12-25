package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.Config;
import com.chenjin.etchedplus.EtchCompat;
import com.mojang.logging.LogUtils;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import org.lwjgl.openal.AL10;
import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicBoolean;

// Record volume: jukebox and music-disc sounds (vanilla and Etched) get the configured multiplier on
// their channel gain. Vanilla note blocks also play in RECORDS, so they are excluded. The instance
// volume, and so the hearing distance, is never changed.
public final class RecordGain {
    // One entry per SoundEngine call in progress on this thread: call kind, identity hash and whether
    // that call's instance is boosted. No SoundInstance reference is kept, so an entry left behind by a
    // call that threw before its RETURN keeps no sound alive. Live nesting is shallow (play() may play
    // another sound from a PlaySoundEvent listener); matching by (kind, id) lets pop() unwind stale
    // entries without corrupting an outer caller's frame.
    public static final byte KIND_ANY=0, KIND_PLAY=1, KIND_VOLUME=2;
    public static final float MAX_GAIN=4.0f;
    private static final int MAX_DEPTH=16;
    private record Entry(byte kind,int id,boolean boosted) {}
    private static final ThreadLocal<ArrayDeque<Entry>> STACK=ThreadLocal.withInitial(ArrayDeque::new);
    private static volatile boolean maxGainSupported=true;
    private static final AtomicBoolean MAX_GAIN_WARNED=new AtomicBoolean();

    private RecordGain() {}

    public static boolean maxGainSupported() { return maxGainSupported; }

    // Raise OpenAL's per-source AL_MAX_GAIN for boosted records. If the OpenAL implementation rejects
    // values above 1.0, keep the default cap, clear the error immediately so it cannot bleed into other
    // sounds, and log once.
    public static void raiseMaxGain(int sourceId) {
        if (!maxGainSupported) return;
        AL10.alSourcef(sourceId,AL10.AL_MAX_GAIN,MAX_GAIN);
        int err=AL10.alGetError();
        if (err!=AL10.AL_NO_ERROR) {
            maxGainSupported=false;
            AL10.alSourcef(sourceId,AL10.AL_MAX_GAIN,1.0f);
            AL10.alGetError();
            if (MAX_GAIN_WARNED.compareAndSet(false,true))
                LogUtils.getLogger().warn("OpenAL rejected AL_MAX_GAIN={} (error 0x{}); keeping vanilla record volume cap",
                        MAX_GAIN,Integer.toHexString(err));
        }
    }

    public static void push(SoundInstance instance) { push(KIND_ANY,instance); }

    public static void push(byte kind,SoundInstance instance) {
        var stack=STACK.get();
        if (stack.size()>=MAX_DEPTH) stack.pollFirst();
        // Never boosted when SoundGainMixin scales the final volume, or when hooks are missing (vanilla volume).
        boolean boost=instance!=null && boosted(instance) && !EtchCompat.directGain() && EtchCompat.recordVolume();
        stack.addLast(new Entry(kind,instance==null ? 0 : System.identityHashCode(instance),boost));
    }

    public static void pop() { STACK.get().pollLast(); }

    public static void pop(byte kind,SoundInstance instance) {
        var stack=STACK.get();
        int id=instance==null ? 0 : System.identityHashCode(instance);
        int drop=0;
        for (var it=stack.descendingIterator(); it.hasNext(); ) {
            var entry=it.next();
            drop++;
            if (entry.kind==kind && entry.id==id) {
                while (drop-->0) stack.pollLast();
                return;
            }
        }
    }

    // The gain for the instance on top of the stack, scaled when that instance is a boosted record.
    public static float scale(float gain) { return scale(gain,SoundSource.RECORDS); }

    public static float scale(float gain,SoundSource source) {
        if (source!=SoundSource.RECORDS) return gain;
        var top=STACK.get().peekLast();
        return top==null || !top.boosted ? gain : multiply(gain);
    }

    // SoundGainMixin: the final channel gain of one sound.
    public static float direct(float gain,SoundInstance instance) {
        return instance!=null && boosted(instance) && EtchCompat.directGain() && EtchCompat.recordVolume() ? multiply(gain) : gain;
    }

    private static float multiply(float gain) {
        if (!Config.CLIENT.isLoaded()) return gain;
        double scale=Config.RECORD_VOLUME.get();
        if (scale==1.0) return gain;
        float result=(float)Math.max(0.0,gain*scale);
        return maxGainSupported ? result : Math.min(1.0f,result);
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
