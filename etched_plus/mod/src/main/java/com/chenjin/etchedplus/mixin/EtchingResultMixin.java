package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.EtchCompat;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

// Etched 3.0.4 creates this anonymous SimpleContainer only for the result. MixinPrecheck confirms
// EtchingMenu still stores an EtchingMenu$2 in its 'result' field before this mixin is applied.
@Mixin(targets="gg.moonflower.etched.common.menu.EtchingMenu$2", remap=false)
abstract class EtchingResultMixin extends SimpleContainer implements EtchCompat.Owned {
    private EtchingResultMixin() { super(1); }

    // Set by EtchingMenuMixin when Etched adds the result slot; the flow may be off for this player.
    @Unique private Player etchedPlus$player;
    public void etchedPlus$owner(Player player) { etchedPlus$player=player; }
    @Unique private boolean etchedPlus$locked() { return EtchCompat.etching(etchedPlus$player); }

    @Override public ItemStack removeItem(int index,int amount) {
        return etchedPlus$locked() ? ItemStack.EMPTY : super.removeItem(index,amount);
    }
    @Override public ItemStack removeItemType(Item item,int amount) {
        return etchedPlus$locked() ? ItemStack.EMPTY : super.removeItemType(item,amount);
    }
    @Override public List<ItemStack> removeAllItems() {
        return etchedPlus$locked() ? List.of() : super.removeAllItems();
    }
    @Override public ItemStack removeItemNoUpdate(int index) {
        return etchedPlus$locked() ? ItemStack.EMPTY : super.removeItemNoUpdate(index);
    }
}
