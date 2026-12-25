package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.audio.PcmDecoder;
import com.chenjin.etchedplus.client.DecodedStream;
import gg.moonflower.etched.api.sound.AbstractOnlineSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.sounds.AudioStream;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

import java.io.*;
import java.util.concurrent.CompletionException;

@Mixin(value=AbstractOnlineSoundInstance.class, remap=false)
abstract class OnlineAudioMixin {
    @Shadow(remap=false)
    private static AudioStream getStream(AudioStream stream, Sound sound) { throw new AssertionError(); }

    // Last check before the sound engine. OpenAL refuses other formats with an unchecked exception inside
    // Channel.attachBufferStream, and that channel is then never released. Closing first makes Etched's
    // reset() fail, so it reports the disc as failed instead of trying the same bytes as MP3.
    @Inject(method="getStream(Lnet/minecraft/client/sounds/AudioStream;Lnet/minecraft/client/resources/sounds/Sound;)Lnet/minecraft/client/sounds/AudioStream;",
            at=@At("HEAD"), remap=false, require=0)
    private static void etchedPlus$guard(AudioStream source, Sound sound, CallbackInfoReturnable<AudioStream> result) {
        if (PcmDecoder.playable(source.getFormat())) return;
        var unsupported=new IOException("Unsupported PCM format: "+source.getFormat());
        try { source.close(); } catch (IOException close) { unsupported.addSuppressed(close); }
        throw new UncheckedIOException(unsupported);
    }

    // Both the native probes and our early return call this helper after choosing a decoder.
    @Inject(method="getStream(Lnet/minecraft/client/sounds/AudioStream;Lnet/minecraft/client/resources/sounds/Sound;)Lnet/minecraft/client/sounds/AudioStream;",
            at=@At("RETURN"), remap=false, require=0, cancellable=true)
    private static void etchedPlus$normalize(AudioStream source, Sound sound, CallbackInfoReturnable<AudioStream> result) {
        try {
            if (sound instanceof AbstractOnlineSoundInstance.OnlineSound online)
                result.setReturnValue(com.chenjin.etchedplus.client.ClientAudio.normalize(online.getURL(),result.getReturnValue()));
        } catch (RuntimeException | LinkageError ignored) { /* keep Etched's stream */ }
    }

    // Fail before Etched's probe try/catch can consume or close another player's stream.
    @Inject(method="/^lambda\\$getStream\\$\\d+$/ desc=/^\\(Lgg\\/moonflower\\/etched\\/api\\/sound\\/AbstractOnlineSoundInstance\\$OnlineSound;ZLnet\\/minecraft\\/client\\/resources\\/sounds\\/Sound;Ljava\\/io\\/InputStream;\\)Lnet\\/minecraft\\/client\\/sounds\\/AudioStream;$/",
            at=@At("HEAD"), remap=false, require=0)
    private static void etchedPlus$claim(AbstractOnlineSoundInstance.OnlineSound online, boolean repeat,
            Sound sound, InputStream raw, CallbackInfoReturnable<AudioStream> result) {
        if (!DecodedStream.claimPlayback(raw))
            throw new CompletionException(new IOException("Etched returned an already claimed audio stream"));
        try { com.chenjin.etchedplus.client.ClientAudio.opened(online.getURL()); }
        catch (RuntimeException | LinkageError ignored) { /* optional usage reporting */ }
    }

    // After progressStartLoading and BufferedInputStream construction, before any native probe.
    // Etched's stream factory (lambda$getStream$3 in 3.0.4), matched by pattern + descriptor. FAILSOFT: if the
    // locals ever differ the injection is skipped (logged) and Etched's native formats keep working.
    @Inject(method="/^lambda\\$getStream\\$\\d+$/ desc=/^\\(Lgg\\/moonflower\\/etched\\/api\\/sound\\/AbstractOnlineSoundInstance\\$OnlineSound;ZLnet\\/minecraft\\/client\\/resources\\/sounds\\/Sound;Ljava\\/io\\/InputStream;\\)Lnet\\/minecraft\\/client\\/sounds\\/AudioStream;$/",
            remap=false, cancellable=true, locals=LocalCapture.CAPTURE_FAILSOFT,
            at=@At(value="INVOKE", target="Ljava/io/InputStream;mark(I)V", ordinal=0, remap=false))
    private static void etchedPlus$decode(AbstractOnlineSoundInstance.OnlineSound online, boolean repeat,
            Sound sound, InputStream raw, CallbackInfoReturnable<AudioStream> result, @Coerce InputStream buffered) {
        DecodedStream stream=null;
        try {
            PcmDecoder decoder=PcmDecoder.select(raw,buffered);
            if (decoder==null) return;
            stream=new DecodedStream(raw,decoder,repeat);
            result.setReturnValue(getStream(stream,sound));
        } catch (IOException | RuntimeException e) {
            try {
                if (stream!=null) stream.close();
                else DecodedStream.closeUnowned(raw);
            } catch (IOException close) { e.addSuppressed(close); }
            // Etched's handleAsync logs the cause, calls onFail and provides EmptyAudioStream.
            throw new CompletionException(e);
        }
    }
}
