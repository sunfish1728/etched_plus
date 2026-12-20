package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.client.RecordGain;
import com.mojang.blaze3d.audio.Channel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// OpenAL sources default to AL_MAX_GAIN 1.0, which would cap any boosted gain.
@Mixin(value=Channel.class,remap=false)
abstract class ChannelMixin {
    @Final @Shadow(remap=false)
    private int f_83642_;

    @Inject(method="m_83666_(F)V",at=@At("HEAD"))
    private void etchedPlus$gain(float volume,CallbackInfo callback) {
        if (volume>1.0f) RecordGain.raiseMaxGain(f_83642_);
    }
}
