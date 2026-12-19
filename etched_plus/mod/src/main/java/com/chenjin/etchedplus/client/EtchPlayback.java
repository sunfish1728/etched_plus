package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.*;
import gg.moonflower.etched.api.sound.OnlineRecordSoundInstance;
import gg.moonflower.etched.api.sound.source.AudioSource.AudioFileType;
import gg.moonflower.etched.api.util.DownloadProgressListener;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.*;
import net.minecraft.util.RandomSource;
import net.minecraftforge.registries.ForgeRegistries;
import java.util.*;

final class EtchPlayback {
    private final Map<Timeline.Event,Local> loops=new HashMap<>();
    private Preview preview;
    private boolean attempted;
    private static class Local extends AbstractTickableSoundInstance {
        Local(SoundEvent sound,BlockPos pos,float gain,float speed,boolean repeat) {
            super(sound,SoundSource.RECORDS,RandomSource.create());
            x=pos.getX()+.5;
            y=pos.getY()+.5;
            z=pos.getZ()+.5;
            looping=repeat;
            volume=gain;
            pitch=speed;
        }
        public void tick() {}
    }
    private static final class Listener implements DownloadProgressListener {
        volatile boolean ready;
        public void progressStartRequest(Component text) {}
        public void progressStartDownload(float size) {}
        public void progressStagePercentage(int percentage) {}
        public void progressStartLoading() {}
        public void onSuccess() { ready=true; }
        public void onFail() {}
    }
    private static final class Preview extends OnlineRecordSoundInstance {
        final Listener listener;
        volatile boolean stopped;
        Preview(String url,BlockPos p,Listener progress) {
            super(url,p.getX()+.5,p.getY()+.45,p.getZ()+.5,.001f,16,progress,AudioFileType.BOTH);
            listener=progress;
        }
        // Etched may finish an asynchronous cache miss after the table has gone away.
        @Override public java.util.concurrent.CompletableFuture<net.minecraft.client.sounds.AudioStream> getStream(
                net.minecraft.client.sounds.SoundBufferLibrary buffers,Sound sound,boolean repeat) {
            return super.getStream(buffers,sound,repeat).thenApply(stream->{
                if (!stopped) return stream;
                try { stream.close(); } catch (java.io.IOException ignored) {}
                throw new java.util.concurrent.CancellationException("Etching preview ended");
            });
        }
        public boolean isStopped() { return stopped || super.isStopped(); }
        void gain(float n) { volume=n; }
    }
    private static SoundEvent event(String id) {
        var key=ResourceLocation.tryParse(id);
        return key==null?null:ForgeRegistries.SOUND_EVENTS.getValue(key);
    }
    void finish(EtchNet.Start job,Timeline timeline,double previous) {
        for (var e:timeline.events()) {
            if ("etched_plus:etching.pop".equals(e.sound()) && previous<e.t() && e.t()<=timeline.duration())
                play(job.pos(),e);
        }
    }
    private static void play(BlockPos pos,Timeline.Event e) {
        var sound=event(e.sound());
        if (sound!=null) Minecraft.getInstance().getSoundManager().play(new Local(sound,pos,e.gain(),e.speed(),false));
    }
    private int fade;
    void tick(EtchNet.Start job,Timeline timeline,double previous,double t) {
        var manager=Minecraft.getInstance().getSoundManager();
        var pos=job.pos();
        double remaining=0;
        for (var e:timeline.events()) {
            if (e.sound()!=null && previous<e.t() && t>=e.t()) {
                play(pos,e);
            }
            if (!e.active(t)) continue;
            if (e.loop_sound()!=null && !loops.containsKey(e)) {
                var sound=event(e.loop_sound());
                if (sound!=null) {
                    var instance=new Local(sound,pos,e.gain(),e.speed(),true);
                    loops.put(e,instance);
                    manager.play(instance);
                }
            }
            if (e.preview_audio()) remaining=(e.until()-t)*job.ticks()/timeline.duration();
        }
        loops.entrySet().removeIf(entry->{
            if (entry.getKey().active(t)) return false;
            manager.stop(entry.getValue());
            return true;
        });
        if (remaining<=0 || !Config.PREVIEW.get() || Config.VOLUME.get()<=0) {
            stopPreview();
            return;
        }
        if (!attempted) {
            attempted=true;
            preview=new Preview(job.track(),pos,new Listener());
            manager.play(preview);
        }
        if (preview==null || !preview.listener.ready) return;
        float gain=(float)(Config.VOLUME.get()*Math.min(1,Math.min(++fade,remaining)/10));
        preview.gain(gain);
    }
    private void stopPreview() {
        if (preview!=null) preview.stopped=true;
        if (preview!=null) Minecraft.getInstance().getSoundManager().stop(preview);
        preview=null;
    }
    void stop() {
        stopPreview();
        loops.values().forEach(Minecraft.getInstance().getSoundManager()::stop);
        loops.clear();
    }
}
