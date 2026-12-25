package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.DiscMusic;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Sophisticated Backpacks Etched Integration, when installed: the one place it reads a disc's length.
@Pseudo
@Mixin(targets="com.absolutebuddies.sophisticatedbackpacksetchedintegration.EtchedDiscHandler",remap=false)
abstract class BackpackDiscMixin {
    @Inject(method="getLengthInTicks(Lnet/minecraft/world/item/ItemStack;)I",at=@At("RETURN"),cancellable=true)
    private void etchedPlus$length(ItemStack disc,CallbackInfoReturnable<Integer> result) {
        result.setReturnValue(DiscMusic.length(disc,result.getReturnValue()));
    }
}
