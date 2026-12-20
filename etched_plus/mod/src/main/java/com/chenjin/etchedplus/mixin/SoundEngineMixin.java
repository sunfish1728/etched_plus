package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.client.RecordGain;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.sounds.SoundSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Record gain (see RecordGain). Vanilla computes a channel gain on three paths:
//  - play() calls calculateVolume(float,SoundSource) directly;
//  - tickNonPaused() and the category slider refresh call calculateVolume(SoundInstance), which
//    calls the float overload.
// Each entry point pushes its instance tagged with kind and identity hash for the duration of the
// call, and the float overload, which holds the vanilla clamp, is the one place the gain is scaled
// (and only when SoundSource is RECORDS). SRG names from joined.tsrg:
// play c(SoundInstance)V = m_120312_, calculateVolume h(SoundInstance)F = m_120327_,
// calculateVolume a(float,SoundSource)F = m_235257_.
@Mixin(value=SoundEngine.class,remap=false)
abstract class SoundEngineMixin {
    @Inject(method="m_120312_(Lnet/minecraft/client/resources/sounds/SoundInstance;)V",at=@At("HEAD"))
    private void etchedPlus$playStart(SoundInstance instance,CallbackInfo callback) {
        RecordGain.push(RecordGain.KIND_PLAY,instance);
    }

    @Inject(method="m_120312_(Lnet/minecraft/client/resources/sounds/SoundInstance;)V",at=@At("RETURN"))
    private void etchedPlus$playEnd(SoundInstance instance,CallbackInfo callback) {
        RecordGain.pop(RecordGain.KIND_PLAY,instance);
    }

    @Inject(method="m_120327_(Lnet/minecraft/client/resources/sounds/SoundInstance;)F",at=@At("HEAD"))
    private void etchedPlus$volumeStart(SoundInstance instance,CallbackInfoReturnable<Float> result) {
        RecordGain.push(RecordGain.KIND_VOLUME,instance);
    }

    @Inject(method="m_120327_(Lnet/minecraft/client/resources/sounds/SoundInstance;)F",at=@At("RETURN"))
    private void etchedPlus$volumeEnd(SoundInstance instance,CallbackInfoReturnable<Float> result) {
        RecordGain.pop(RecordGain.KIND_VOLUME,instance);
    }

    // No upper clamp: values above 1 reach Channel.setVolume, and ChannelMixin raises AL_MAX_GAIN for them.
    @Inject(method="m_235257_(FLnet/minecraft/sounds/SoundSource;)F",at=@At("RETURN"),cancellable=true)
    private void etchedPlus$records(float volume,SoundSource source,CallbackInfoReturnable<Float> result) {
        result.setReturnValue(RecordGain.scale(result.getReturnValue(),source));
    }
}
