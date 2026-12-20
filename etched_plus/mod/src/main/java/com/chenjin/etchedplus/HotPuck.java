package com.chenjin.etchedplus;

import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.inventory.FurnaceResultSlot;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import java.util.List;
import java.util.function.LongSupplier;

public final class HotPuck extends Item {
    static LongSupplier clock = () -> 0;
    HotPuck() { super(new Properties().stacksTo(1)); }

    public static void extracted(int slot, ItemStack stack, long now) {
        extracted(slot, stack, now, PressAssets.HOT.get());
    }
    static void extracted(int slot, ItemStack stack, long now, Item hot) {
        if (slot == 2 && stack.is(hot)) startCooling(stack, now);
    }
    private static void startCooling(ItemStack stack, long now) {
        var tag = stack.getOrCreateTag();
        if (PressRules.start(tag,now)) VinylData.write(stack,VinylData.copy(tag));
    }
    static ItemStack check(ItemStack stack, Level level) {
        if (level.isClientSide || !stack.is(PressAssets.HOT.get())) return stack;
        long now = level.getGameTime();
        startCooling(stack, now);
        return PressRules.expired(stack.getTag(),now,limit(stack))
                ? VinylData.make(PressAssets.COLD.get(),stack) : stack;
    }
    @Override public net.minecraft.world.InteractionResultHolder<ItemStack> use(Level level,Player player,net.minecraft.world.InteractionHand hand) {
        var held = player.getItemInHand(hand);
        var result = check(held,level);
        if (result != held) player.setItemInHand(hand,result);
        return net.minecraft.world.InteractionResultHolder.pass(result);
    }
    @Override public net.minecraft.world.InteractionResult useOn(net.minecraft.world.item.context.UseOnContext context) {
        var player = context.getPlayer();
        if (player != null) use(context.getLevel(),player,context.getHand());
        return net.minecraft.world.InteractionResult.PASS;
    }
    @Override public void inventoryTick(ItemStack stack,Level level,Entity owner,int slot,boolean selected) {
        if (owner instanceof Player p && p.getInventory().getItem(slot)==stack) {
            ItemStack result = check(stack,level);
            if (result != stack) p.getInventory().setItem(slot,result);
        }
    }
    @Override public boolean onEntityItemUpdate(ItemStack stack,ItemEntity entity) {
        boolean fresh = !PressRules.validStart(stack.getTag(),entity.level().getGameTime());
        ItemStack result = check(stack,entity.level());
        if (!entity.level().isClientSide && (result != stack || fresh)) entity.setItem(result.copy());
        return false;
    }
    static void smelt(PlayerEvent.ItemSmeltedEvent e) { check(e.getSmelting(),e.getEntity().level()); }
    static void crafted(PlayerEvent.ItemCraftedEvent e) { check(e.getCrafting(),e.getEntity().level()); }

    static void slots(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || e.player.level().isClientSide) return;
        var menu = e.player.containerMenu;
        var carried = menu.getCarried();
        var result = check(carried,e.player.level());
        if (result != carried) menu.setCarried(result);
        for (var slot : menu.slots) {
            if (slot instanceof FurnaceResultSlot ||
                    (slot.container instanceof AbstractFurnaceBlockEntity && slot.getSlotIndex()==2)) continue;
            var stack = slot.getItem();
            if (!stack.is(PressAssets.HOT.get())) continue;
            if (!writable(slot,e.player)) continue;
            boolean fresh = !PressRules.validStart(stack.getTag(),e.player.level().getGameTime());
            result = check(stack,e.player.level());
            try {
                if (result != stack) slot.set(result);
                else if (fresh) slot.setChanged();
            } catch (RuntimeException error) {
                com.mojang.logging.LogUtils.getLogger().warn("Skipped hot puck slot update in {}",e.player.containerMenu.getClass().getName(),error);
            }
        }
    }
    // Only touch slots backed by plain vanilla-style containers that accept a direct write. Other mods' preview,
    // read-only or handler-wrapped slots are left alone; the puck still cools once it reaches an inventory or hand.
    private static boolean writable(net.minecraft.world.inventory.Slot slot, Player player) {
        if (slot instanceof net.minecraftforge.items.SlotItemHandler) return false;
        if (slot.getClass().getName().startsWith("net.minecraft.") == false
                && slot.getClass() != net.minecraft.world.inventory.Slot.class) return false;
        if (!(slot.container instanceof net.minecraft.world.entity.player.Inventory
                || slot.container instanceof net.minecraft.world.SimpleContainer
                || slot.container instanceof net.minecraft.world.level.block.entity.BaseContainerBlockEntity)) return false;
        return slot.allowModification(player) && slot.mayPickup(player);
    }
    private static int limit(ItemStack stack) {
        var data=VinylData.read(stack.getTag());
        return Config.SERVER.isLoaded()?data.seconds(Config.BLACK_COOL.get(),Config.COOL.get()):data.seconds(90,60);
    }
    public static int light(ItemStack stack,long now) {
        int seconds=limit(stack);
        return PressRules.light(PressRules.left(stack.getTag(),now,seconds),seconds);
    }
    private int ticks(ItemStack stack) { return PressRules.left(stack.getTag(),clock.getAsLong(),limit(stack)); }
    @Override public boolean isBarVisible(ItemStack stack) { return true; }
    @Override public int getBarWidth(ItemStack stack) { return PressRules.width(ticks(stack),limit(stack)); }
    @Override public int getBarColor(ItemStack stack) { return PressRules.color(ticks(stack),limit(stack)); }
    @Override public void appendHoverText(ItemStack stack,Level level,List<Component> lines,TooltipFlag flag) {
        lines.add(Component.translatable("press.etched_plus.heat",PressRules.seconds(ticks(stack))));
    }
}
