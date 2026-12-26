package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.block.model.*;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.*;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ChunkRenderTypeSet;
import net.minecraftforge.client.event.ModelEvent;
import net.minecraftforge.client.model.BakedModelWrapper;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.*;
import net.minecraftforge.fml.common.Mod;
import java.util.List;

@Mod.EventBusSubscriber(modid="etched_plus",bus=Mod.EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
public final class TurntableModels {
    static ResourceLocation id(String part) { return new ResourceLocation("etched_plus","block/turntable/"+part); }
    static final ResourceLocation DECK=id("deck"),HORN=id("horn"),ARM=id("tonearm"),PLATTER=id("platter"),
            RECORD=id("record"),BODY=id("body"),ITEM=id("item"),BOTH=id("item_horn");

    @SubscribeEvent public static void register(ModelEvent.RegisterAdditional event) {
        for (var key:List.of(DECK,HORN,ARM,PLATTER,RECORD,BODY,ITEM,BOTH)) event.register(key);
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void bake(ModelEvent.ModifyBakingResult event) {
        var models=event.getModels();
        var body=models.get(BODY);
        var item=models.get(ITEM);
        var both=models.get(BOTH);
        if (body==null || item==null || both==null) return;
        // Named keys only: some mods make this map lazy, where walking all of it is slow or refused.
        models.computeIfPresent(new ModelResourceLocation(new ResourceLocation("jukebox"),"inventory"),(key,base)->
            new BakedModelWrapper<BakedModel>(base) {
                private final ItemOverrides overrides=new ItemOverrides() {
                    @Override public BakedModel resolve(BakedModel model,ItemStack stack,ClientLevel level,
                                                        LivingEntity entity,int seed) {
                        if (Config.bool(Config.TURNTABLE)) return Config.bool(Config.HORN)?both:item;
                        return base.getOverrides().resolve(base,stack,level,entity,seed);
                    }
                };
                @Override public ItemOverrides getOverrides() { return overrides; }
            });
        for (var state:Blocks.JUKEBOX.getStateDefinition().getPossibleStates())
            models.computeIfPresent(BlockModelShaper.stateToModelLocation(state),(key,base)->
            new BakedModelWrapper<BakedModel>(base) {
                private BakedModel selected() { return Config.bool(Config.TURNTABLE)?body:base; }
                @Override public List<BakedQuad> getQuads(BlockState state,Direction side,RandomSource random) {
                    return selected().getQuads(state,side,random);
                }
                @Override public List<BakedQuad> getQuads(BlockState state,Direction side,RandomSource random,
                                                           ModelData data,RenderType type) {
                    return selected().getQuads(state,side,random,data,type);
                }
                @Override public ChunkRenderTypeSet getRenderTypes(BlockState state,RandomSource random,ModelData data) {
                    return selected().getRenderTypes(state,random,data);
                }
                @Override public TextureAtlasSprite getParticleIcon(ModelData data) {
                    return selected().getParticleIcon(data);
                }
            });
    }

    @Mod.EventBusSubscriber(modid="etched_plus",value=Dist.CLIENT)
    public static final class Changes {
        private static boolean enabled=true,horn=true;
        @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
            if (event.phase!=TickEvent.Phase.END || !Config.CLIENT.isLoaded()) return;
            boolean next=Config.bool(Config.TURNTABLE),brass=Config.bool(Config.HORN);
            var mc=Minecraft.getInstance();
            if (mc.level!=null && !mc.isPaused()) TurntableMotion.clock++;
            if (next) TurntableRenderer.listen(mc);
            if (enabled==next && horn==brass) return;
            enabled=next;
            horn=brass;
            if (mc.level!=null) mc.levelRenderer.allChanged();
        }
    }
}
