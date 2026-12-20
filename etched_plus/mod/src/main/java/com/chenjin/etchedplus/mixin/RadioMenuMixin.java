package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.RadioNet;
import gg.moonflower.etched.common.blockentity.RadioBlockEntity;
import gg.moonflower.etched.common.menu.RadioMenu;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerLevelAccess;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.function.Consumer;

@Mixin(value=RadioMenu.class,remap=false)
public abstract class RadioMenuMixin implements RadioNet.Target {
    @Shadow @Final @Mutable private Consumer<String> urlConsumer;
    @Unique private RadioBlockEntity etchedPlus$target;

    @Inject(method="<init>(ILnet/minecraft/world/entity/player/Inventory;Lnet/minecraft/world/inventory/ContainerLevelAccess;Ljava/util/function/Consumer;)V",at=@At("RETURN"))
    private void etchedPlus$captureRadio(int id, Inventory inventory, ContainerLevelAccess access,
                                         Consumer<String> consumer, CallbackInfo ci) {
        if (inventory.player instanceof net.minecraft.server.level.ServerPlayer player) {
            access.execute((level,pos)->{
                if (level.getBlockEntity(pos) instanceof RadioBlockEntity radio) etchedPlus$target=radio;
            });
            urlConsumer=url->{
                if (RadioNet.allowWrite(player,(RadioMenu)(Object)this,etchedPlus$target)) consumer.accept(url);
            };
        }
    }
    public RadioBlockEntity etchedPlus$radio() { return etchedPlus$target; }
}
