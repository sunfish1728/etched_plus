package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.EtchJobs;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=HopperBlockEntity.class, remap=false)
abstract class HopperMixin {
    // Shared by hoppers and hopper minecarts.
    @Inject(method="m_59331_(Lnet/minecraft/world/Container;Lnet/minecraft/world/entity/item/ItemEntity;)Z",
            at=@At("HEAD"),cancellable=true)
    private static void etchedPlus$pickup(Container target,ItemEntity item,CallbackInfoReturnable<Boolean> ci) {
        if (EtchJobs.locked(item.getPersistentData(),item.level().getGameTime())) ci.setReturnValue(false);
    }
}
