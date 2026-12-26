package com.chenjin.etchedplus;

import gg.moonflower.etched.common.item.EtchedMusicDiscItem;
import gg.moonflower.etched.core.registry.EtchedItems;
import net.minecraft.client.color.item.*;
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
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import java.util.*;
import com.chenjin.etchedplus.client.PatternAtlas;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.client.model.data.ModelData;
import com.mojang.blaze3d.vertex.PoseStack;
import static com.chenjin.etchedplus.PressAssets.*;

@Mod.EventBusSubscriber(modid="etched_plus",bus=Mod.EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
public final class VinylModels {
    private static final ResourceLocation KIND=new ResourceLocation("etched_plus","vinyl_kind");
    private static final List<String> PATTERNS=List.of("flat","cross","eye","parallel","star","gold");

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        event.enqueueWork(()->{
            var mods=net.minecraftforge.fml.ModList.get();
            if (mods.isLoaded("sodiumdynamiclights"))
                try { com.chenjin.etchedplus.compat.PuckLights.register(); }
                catch (LinkageError | RuntimeException failure) {
                    com.mojang.logging.LogUtils.getLogger().warn("Dynamic lights integration unavailable",failure);
                }
            if (mods.isLoaded("subtle_effects"))
                RecordPress.steamTicker=com.chenjin.etchedplus.compat.PuckSteam.register();
            // Common setup registered the station definitions first; scenes follow the client config.
            if (com.chenjin.etchedplus.compat.cinematic.StationIds.ENABLED && mods.isLoaded("cinematic")) {
                try { com.chenjin.etchedplus.compat.cinematic.CinematicScenes.register(); }
                catch (LinkageError | RuntimeException old) { com.mojang.logging.LogUtils.getLogger().warn("Cinematic Interactions scenes not usable",old); }
            }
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
            if (index>=10) return tint(stack,index-10);
            var data=VinylData.read(stack.getTag());
            return index==0 && data.kind().equals("dyed")?data.color():-1;
        },HOT.get(),COLD.get(),ROUGH.get());
        event.register((stack,index)->index>=10?tint(stack,index-10):index!=0 || clear(stack)?-1:((DyeableLeatherItem)stack.getItem()).getColor(stack),
                EtchedItems.BLANK_MUSIC_DISC.get());
        // Etched registers first (mods.toml: ordering AFTER etched). Its colours stay for everything else.
        var disc=EtchedItems.ETCHED_MUSIC_DISC.get();
        event.register(discColor(provider(event.getItemColors(),disc)),disc);
    }
    // Registered providers, not a hook on ItemColors.getColor: Embeddium and Rubidium call the provider directly.
    static ItemColor discColor(ItemColor etched) {
        return (stack,index)->{
            if (index>=10) return tint(stack,index-10);
            // display.color counts only on discs that went through this mod's steps.
            if (index==0 && stack.hasTag() && stack.getTag().contains("etched_plus:vinyl")) {
                var display=stack.getTagElement("display");
                if (display!=null && display.contains("color",net.minecraft.nbt.Tag.TAG_ANY_NUMERIC))
                    return display.getInt("color")&0xffffff;
            }
            return etched.getColor(stack,index);
        };
    }
    private static ItemColor provider(ItemColors colors,Item item) {
        try {
            Map<?,ItemColor> all=ObfuscationReflectionHelper.getPrivateValue(ItemColors.class,colors,"f_92674_");
            var found=all.get(net.minecraftforge.registries.ForgeRegistries.ITEMS.getDelegateOrThrow(item));
            if (found!=null) return found;
        } catch (RuntimeException changed) {
            com.mojang.logging.LogUtils.getLogger().warn("Cannot read Etched's disc colours; using the same rule",changed);
        }
        return VinylModels::etchedColor;
    }
    // Etched 3.0.4's own provider.
    public static int etchedColor(ItemStack stack,int index) {
        if (index==0) return EtchedMusicDiscItem.getDiscColor(stack);
        if (index>2 || !EtchedMusicDiscItem.getPattern(stack).isColorable()) return -1;
        return index==1 ? EtchedMusicDiscItem.getLabelPrimaryColor(stack) : EtchedMusicDiscItem.getLabelSecondaryColor(stack);
    }
    private static boolean clear(ItemStack stack) {
        return VinylData.body(stack.getTag()).kind().equals("clear");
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
        var shapes=Map.of("etched:blank_music_disc","blank","etched:etched_music_disc","etched",
                "etched_plus:hot_vinyl_puck","puck","etched_plus:cold_vinyl_puck","puck",
                "etched_plus:rough_vinyl_disc","rough");
        shapes.forEach((name,shape)->{
            var key=new ModelResourceLocation(new ResourceLocation(name),"inventory");
            var cache=new LinkedHashMap<Signature,BakedModel>(32,.75f,true) {
                @Override protected boolean removeEldestEntry(Map.Entry<Signature,BakedModel> e) { return size()>128; }
            };
            models.computeIfPresent(key,(id,base)->new BakedModelWrapper<BakedModel>(base) {
                private final ItemOverrides overrides=new ItemOverrides() {
                    @Override public BakedModel resolve(BakedModel ignored,ItemStack stack,ClientLevel level,
                                                        LivingEntity entity,int seed) {
                        BakedModel selected=base.getOverrides().resolve(base,stack,level,entity,seed);
                        if (shape.equals("blank") && clear(stack)) selected=blank;
                        if (shape.equals("etched") && clear(stack)) {
                            int pattern=EtchedMusicDiscItem.getPattern(stack).ordinal();
                            selected=discs.get(pattern<discs.size()?pattern:0);
                        }
                        var layers=VinylData.body(stack.getTag()).layers();
                        // Pattern sprites only exist when PatternAtlasMixin applied and generated them; otherwise show the plain disc.
                        if (selected==null || layers.isEmpty() || !EtchCompat.patterns() || !PatternAtlas.ready()) return selected;
                        return cache.computeIfAbsent(new Signature(selected,layers),s->{
                            try { return new Painted(s,shape); }
                            catch (RuntimeException ex) { return s.model(); }
                        });
                    }
                };
                @Override public ItemOverrides getOverrides() { return overrides; }
            });
        });
    }
    public static int tint(ItemStack stack,int index) {
        if (!stack.is(HOT.get()) && !stack.is(COLD.get()) && !stack.is(ROUGH.get())
                && !stack.is(EtchedItems.BLANK_MUSIC_DISC.get()) && !stack.is(EtchedItems.ETCHED_MUSIC_DISC.get())) return -1;
        var layers=VinylData.body(stack.getTag()).layers();
        return index<layers.size()?layers.get(index).tint():-1;
    }
    private record Signature(BakedModel model,List<VinylData.Layer> layers) {}
    private static final class Painted extends BakedModelWrapper<BakedModel> {
        private final List<BakedQuad> quads;
        Painted(Signature s,String shape) {
            super(s.model);
            var source=s.model.getQuads(null,null,RandomSource.create(42),ModelData.EMPTY,null);
            var output=new ArrayList<BakedQuad>();
            for (var q:source) if (q.getTintIndex()<=0) output.add(q);
            for (int i=0;i<s.layers.size();i++) {
                var sprite=PatternAtlas.sprite(shape,s.layers.get(i));
                for (var q:source) {
                    if (q.getTintIndex()>0 || q.getDirection().getAxis()!=Direction.Axis.Z) continue;
                    var vertices=q.getVertices().clone();
                    var old=q.getSprite();
                    if (old==null || old.getU1()==old.getU0() || old.getV1()==old.getV0()) continue;
                    for (int k=0;k<vertices.length;k+=vertices.length/4) {
                        float u=Float.intBitsToFloat(vertices[k+4]),v=Float.intBitsToFloat(vertices[k+5]);
                        vertices[k+4]=Float.floatToRawIntBits(sprite.getU(16*(u-old.getU0())/(old.getU1()-old.getU0())));
                        vertices[k+5]=Float.floatToRawIntBits(sprite.getV(16*(v-old.getV0())/(old.getV1()-old.getV0())));
                    }
                    output.add(new BakedQuad(vertices,10+i,q.getDirection(),sprite,q.isShade()));
                }
            }
            // Coplanar, unsorted faces preserve paint order and leave heat and label quads last.
            for (var q:source) if (q.getTintIndex()>0) output.add(q);
            quads=List.copyOf(output);
        }
        @Override public List<BakedQuad> getQuads(BlockState state,Direction side,RandomSource random) {
            return side==null?quads:List.of();
        }
        @Override public List<BakedQuad> getQuads(BlockState state,Direction side,RandomSource random,ModelData data,RenderType type) {
            return getQuads(state,side,random);
        }
        @Override public List<BakedModel> getRenderPasses(ItemStack stack,boolean fabulous) { return List.of(this); }
        @Override public List<RenderType> getRenderTypes(ItemStack stack,boolean fabulous) {
            return List.of(net.minecraftforge.client.ForgeRenderTypes.ITEM_UNSORTED_TRANSLUCENT.get());
        }
        @Override public BakedModel applyTransform(ItemDisplayContext context,PoseStack pose,boolean left) {
            originalModel.applyTransform(context,pose,left);
            return this;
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
            for (var layer:data.layers()) {
                var line=Component.translatable(layer.pattern().key()).append(String.format(Locale.ROOT," #%06X",layer.color()));
                if (layer.clear()) line.append(" ").append(Component.translatable("vinyl.etched_plus.clear"));
                event.getToolTip().add(line);
            }
        }
    }
}
