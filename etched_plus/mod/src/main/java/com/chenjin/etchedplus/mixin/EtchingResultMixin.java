package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.Config;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;

// Etched 3.0.4 creates this anonymous SimpleContainer only for the result.
@Mixin(targets="gg.moonflower.etched.common.menu.EtchingMenu$2", remap=false)
abstract class EtchingResultMixin extends SimpleContainer {
    private EtchingResultMixin() { super(1); }

    @Override public ItemStack removeItem(int index,int amount) {
        return Config.ETCH.get() ? ItemStack.EMPTY : super.removeItem(index,amount);
    }
    @Override public ItemStack removeItemType(Item item,int amount) {
        return Config.ETCH.get() ? ItemStack.EMPTY : super.removeItemType(item,amount);
    }
    @Override public List<ItemStack> removeAllItems() {
        return Config.ETCH.get() ? List.of() : super.removeAllItems();
    }
    @Override public ItemStack removeItemNoUpdate(int index) {
        return Config.ETCH.get() ? ItemStack.EMPTY : super.removeItemNoUpdate(index);
    }
}
