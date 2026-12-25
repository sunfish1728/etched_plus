package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.client.FailedUrls;
import gg.moonflower.etched.api.sound.SoundTracker;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;

@Mixin(value=SoundTracker.class, remap=false)
abstract class SoundTrackerMixin {
    @Shadow(remap=false) @Final @Mutable
    private static Set<String> FAILED_URLS;

    @Inject(method="<clinit>", at=@At("TAIL"), remap=false, require=0)
    private static void etchedPlus$failed(CallbackInfo callback) {
        FAILED_URLS=new FailedUrls();
    }
}
