package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.client.Mp3Frames;
import gg.moonflower.etched.api.util.Mp3InputStream;
import gg.moonflower.etched.javazoom.jl.decoder.SampleBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value=Mp3InputStream.class, remap=false)
abstract class Mp3InputStreamMixin {
    // Etched copies the whole array and advances by its length. Mono and low sample rate frames fill
    // only a half or a quarter of it, so they played 2 to 4 times too long with gaps.
    @Redirect(method="fillBuffer()Z", require=0, remap=false, at=@At(value="INVOKE", remap=false,
            target="Lgg/moonflower/etched/javazoom/jl/decoder/SampleBuffer;getBuffer()[S"))
    private short[] etchedPlus$samples(SampleBuffer frame) {
        return Mp3Frames.samples(frame);
    }
}
