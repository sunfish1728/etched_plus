package com.chenjin.etchedplus;

import gg.moonflower.etched.common.item.EtchedMusicDiscItem;
import gg.moonflower.etched.core.registry.EtchedItems;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.client.resources.model.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.*;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.*;
import net.minecraftforge.client.model.BakedModelWrapper;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.eventbus.api.*;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import java.util.*;
import static com.chenjin.etchedplus.PressAssets.*;

@Mod.EventBusSubscriber(modid="etched_plus",bus=Mod.EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
public final class VinylModels {
    private static final ResourceLocation KIND=new ResourceLocation("etched_plus","vinyl_kind");
    private static final List<String> PATTERNS=List.of("flat","cross","eye","parallel","star","gold");

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        event.enqueueWork(()->{
            for (var item:List.of(HOT,COLD,ROUGH))
                ItemProperties.register(item.get(),KIND,(stack,level,entity,seed)->
                    switch (VinylData.read(stack.getTag()).kind()) {
                        case "clear" -> .5f;
                        case "dyed" -> 1f;
                        default -> 0f;
                    });
        });
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void colors(RegisterColorHandlersEvent.Item event) {
        event.register((stack,index)->index==0?VinylData.pellet(stack).color():-1,DYED.get());
        event.register((stack,index)->{
            var data=VinylData.read(stack.getTag());
            return index==0 && data.kind().equals("dyed")?data.color():-1;
        },HOT.get(),COLD.get(),ROUGH.get());
        event.register((stack,index)->index!=0 || clear(stack)?-1:((DyeableLeatherItem)stack.getItem()).getColor(stack),
                EtchedItems.BLANK_MUSIC_DISC.get());
    }
    private static boolean clear(ItemStack stack) {
        return VinylData.CLEAR.equals(VinylData.body(stack.getTag()));
    }
    private static ResourceLocation model(String name) {
        return new ResourceLocation("etched_plus","item/clear_"+name);
    }
    @SubscribeEvent public static void register(ModelEvent.RegisterAdditional event) {
        event.register(model("blank_music_disc"));
        for (String pattern:PATTERNS) event.register(model(pattern+"_etched_music_disc"));
    }
    @SubscribeEvent public static void bake(ModelEvent.ModifyBakingResult event) {
        var models=event.getModels();
        var blank=models.get(model("blank_music_disc"));
        var discs=PATTERNS.stream().map(p->models.get(model(p+"_etched_music_disc"))).toList();
        for (String name:List.of("blank_music_disc","etched_music_disc")) {
            var key=new ModelResourceLocation(new ResourceLocation("etched",name),"inventory");
            models.computeIfPresent(key,(id,base)->new BakedModelWrapper<BakedModel>(base) {
                private final ItemOverrides overrides=new ItemOverrides() {
                    @Override public BakedModel resolve(BakedModel ignored,ItemStack stack,ClientLevel level,
                                                        LivingEntity entity,int seed) {
                        if (!clear(stack)) return base.getOverrides().resolve(base,stack,level,entity,seed);
                        if (stack.is(EtchedItems.BLANK_MUSIC_DISC.get())) return blank;
                        int pattern=EtchedMusicDiscItem.getPattern(stack).ordinal();
                        return discs.get(pattern<discs.size()?pattern:0);
                    }
                };
                @Override public ItemOverrides getOverrides() { return overrides; }
            });
        }
    }
    @Mod.EventBusSubscriber(modid="etched_plus",value=Dist.CLIENT)
    public static final class Tooltips {
        @SubscribeEvent public static void tooltip(ItemTooltipEvent event) {
            var stack=event.getItemStack();
            if (stack.isEmpty()) return;
            VinylData data;
            if (stack.is(RESIN.get())) data=VinylData.CLEAR;
            else if (stack.is(DYED.get())) data=VinylData.pellet(stack);
            else if (stack.is(PELLETS.get()) || stack.is(HOT.get()) || stack.is(COLD.get()) || stack.is(ROUGH.get())
                    || stack.is(EtchedItems.BLANK_MUSIC_DISC.get()) || stack.is(EtchedItems.ETCHED_MUSIC_DISC.get()))
                data=VinylData.body(stack.getTag());
            else return;
            event.getToolTip().add(Component.translatable("vinyl.etched_plus."+data.kind(),
                    String.format(Locale.ROOT,"%06X",data.color())));
        }
    }
}
