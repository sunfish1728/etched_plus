package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.client.RecordGain;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.*;

// Record gain on the final value each path hands to Channel.setVolume, so it also works when another mod
// (Dynamic Surroundings) replaces the volume calculation. SoundEngineMixin is the fallback; RecordGain uses
// only one of the two. SRG names: play = m_120312_, tickNonPaused = m_120326_, calculateVolume = m_120327_,
// m_120279_ = the per-sound lambda of updateCategoryVolume.
// Low priority: another mod's redirect of the same call wins instead of failing to apply.
@Mixin(value=SoundEngine.class,remap=false,priority=500)
abstract class SoundGainMixin {
    @Shadow private float m_120327_(SoundInstance sound) { throw new AssertionError(); }

    // Float locals of play(): instance volume, hearing distance, channel gain, pitch.
    @ModifyVariable(method="m_120312_(Lnet/minecraft/client/resources/sounds/SoundInstance;)V",
            at=@At("STORE"),ordinal=2)
    private float etchedPlus$playGain(float gain,SoundInstance sound) { return RecordGain.direct(gain,sound); }

    @Redirect(method={"m_120326_()V",
            "m_120279_(Lnet/minecraft/client/resources/sounds/SoundInstance;Lnet/minecraft/client/sounds/ChannelAccess$ChannelHandle;)V"},
            at=@At(value="INVOKE",target="Lnet/minecraft/client/sounds/SoundEngine;m_120327_(Lnet/minecraft/client/resources/sounds/SoundInstance;)F"))
    private float etchedPlus$refreshGain(SoundEngine engine,SoundInstance sound) {
        return RecordGain.direct(m_120327_(sound),sound);
    }
}
