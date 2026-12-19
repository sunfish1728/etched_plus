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

    // After progressStartLoading and BufferedInputStream construction, before any native probe.
    @Inject(method="lambda$getStream$3", remap=false, cancellable=true, locals=LocalCapture.CAPTURE_FAILHARD,
            at=@At(value="INVOKE", target="Ljava/io/InputStream;mark(I)V", ordinal=0, remap=false))
    private static void etchedPlus$decode(AbstractOnlineSoundInstance.OnlineSound online, boolean repeat,
            Sound sound, InputStream raw, CallbackInfoReturnable<AudioStream> result, @Coerce InputStream buffered) {
        try {
            PcmDecoder decoder=PcmDecoder.select(raw,buffered);
            if (decoder!=null)
                result.setReturnValue(getStream(new DecodedStream(raw,decoder,repeat),sound));
        } catch (IOException | RuntimeException e) {
            try { raw.close(); } catch (IOException close) { e.addSuppressed(close); }
            // Etched's handleAsync logs the cause, calls onFail and provides EmptyAudioStream.
            throw new CompletionException(e);
        }
    }
}
