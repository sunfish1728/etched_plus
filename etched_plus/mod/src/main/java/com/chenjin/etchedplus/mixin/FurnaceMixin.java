package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.HotPuck;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=AbstractFurnaceBlockEntity.class, remap=false)
abstract class FurnaceMixin {
    // Both Forge wrappers call removeItem only for committed extractions.
    @Inject(method="m_7407_(II)Lnet/minecraft/world/item/ItemStack;", at=@At("RETURN"))
    private void etchedPlus$remove(int slot, int count, CallbackInfoReturnable<ItemStack> ci) {
        etchedPlus$stamp(slot, ci.getReturnValue());
    }

    @Inject(method="m_8016_(I)Lnet/minecraft/world/item/ItemStack;", at=@At("RETURN"))
    private void etchedPlus$removeNoUpdate(int slot, CallbackInfoReturnable<ItemStack> ci) {
        etchedPlus$stamp(slot, ci.getReturnValue());
    }

    @Unique
    private void etchedPlus$stamp(int slot, ItemStack stack) {
        var level = ((AbstractFurnaceBlockEntity)(Object)this).getLevel();
        if (level != null && !level.isClientSide) HotPuck.extracted(slot, stack, level.getGameTime());
    }
}
