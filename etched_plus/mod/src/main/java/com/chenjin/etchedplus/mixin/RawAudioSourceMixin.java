package com.chenjin.etchedplus.mixin;

import gg.moonflower.etched.api.sound.source.RawAudioSource;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.io.InputStream;
import java.util.concurrent.CompletableFuture;

@Mixin(value=RawAudioSource.class, remap=false)
abstract class RawAudioSourceMixin {
    // Bypass only the cached-stream null check. Etched still shares locationFuture
    // and invokes the supplier on its own executor for each playback.
    @Redirect(method="openStream()Ljava/util/concurrent/CompletableFuture;", require=0, remap=false,
            at=@At(value="FIELD", opcode=Opcodes.GETFIELD, ordinal=0, remap=false,
                    target="Lgg/moonflower/etched/api/sound/source/RawAudioSource;stream:Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<InputStream> etchedPlus$freshStream(RawAudioSource source) {
        return null;
    }
}
