package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.VinylModels;
import net.minecraft.client.color.item.ItemColors;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=ItemColors.class,remap=false)
abstract class PatternTintMixin {
    @Inject(method="m_92676_",at=@At("HEAD"),cancellable=true)
    private void etchedPlus$tint(ItemStack stack,int index,CallbackInfoReturnable<Integer> result) {
        // 只有帶 etched_plus:vinyl 的唱片（走過本模組流程）才採用 display.color；其他來源寫入的 display.color 不覆蓋 Etched 著色。
        if (index>=10 && index<16) {
            int tint=VinylModels.tint(stack,index-10);
            if (tint>=0) result.setReturnValue(tint);
        } else if (index==0 && stack.hasTag() && stack.getTag().contains("etched_plus:vinyl")
                && stack.getTagElement("display")!=null
                && stack.getTagElement("display").contains("color",net.minecraft.nbt.Tag.TAG_ANY_NUMERIC)
                && stack.is(gg.moonflower.etched.core.registry.EtchedItems.ETCHED_MUSIC_DISC.get())) {
            result.setReturnValue(stack.getTagElement("display").getInt("color")&0xffffff);
        }
    }
}
