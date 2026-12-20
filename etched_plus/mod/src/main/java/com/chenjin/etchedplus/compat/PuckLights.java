package com.chenjin.etchedplus.compat;

import com.chenjin.etchedplus.*;
import dev.lambdaurora.lambdynlights.api.*;
import dev.lambdaurora.lambdynlights.api.item.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import java.util.*;

public final class PuckLights {
    // Rebuilt on the client thread every client tick and never changed after it is published.
    // Render-time getLuminance calls only read it.
    private record Snapshot(ClientLevel level,Set<ItemStack> stacks) {}
    private static volatile Snapshot snapshot=new Snapshot(null,Collections.emptySet());

    public static void register() {
        ItemLightSources.registerItemLightSource(new ItemLightSource(PressAssets.HOT.getId(),PressAssets.HOT.get(),false) {
            // SDL also queries armour, frames and accessory slots; the snapshot only holds hands and item entities.
            @Override public int getLuminance(ItemStack stack) {
                var level=Minecraft.getInstance().level;
                if (level==null || !Config.CLIENT.isLoaded() || !Config.bool(Config.DYNAMIC_LIGHTS)) return 0;
                var snap=PuckLights.snapshot;
                return snap.level()==level && snap.stacks().contains(stack) ? HotPuck.light(stack,level.getGameTime()) : 0;
            }
        });
        DynamicLightHandlers.registerDynamicLightHandler(PressAssets.TYPE.get(),new DynamicLightHandler<PressEntity>() {
            public int getLuminance(PressEntity press) {
                long age=press.pressingAge();
                return age>=4 && age<14 && Config.CLIENT.isLoaded() && Config.bool(Config.DYNAMIC_LIGHTS) ? 6 : 0;
            }
            public boolean isWaterSensitive(PressEntity press) { return false; }
        });
        MinecraftForge.EVENT_BUS.addListener((TickEvent.ClientTickEvent event)->{
            if (event.phase==TickEvent.Phase.END) refresh();
        });
    }

    // Client thread. A null level (logout) or a different level (dimension change) gets an empty set,
    // so stacks from an old world are not kept.
    private static void refresh() {
        var level=Minecraft.getInstance().level;
        Set<ItemStack> stacks=Collections.emptySet();
        if (level!=null && Config.CLIENT.isLoaded() && Config.bool(Config.DYNAMIC_LIGHTS)) {
            Set<ItemStack> set=Collections.newSetFromMap(new IdentityHashMap<>());
            for (var entity:level.entitiesForRendering()) {
                if (entity instanceof ItemEntity drop) accept(set,drop.getItem());
                else if (entity instanceof LivingEntity living) {
                    accept(set,living.getMainHandItem());
                    accept(set,living.getOffhandItem());
                }
            }
            stacks=Collections.unmodifiableSet(set);
        }
        snapshot=new Snapshot(level,stacks);
    }
    private static void accept(Set<ItemStack> into,ItemStack stack) {
        if (stack.is(PressAssets.HOT.get())) into.add(stack);
    }
}
