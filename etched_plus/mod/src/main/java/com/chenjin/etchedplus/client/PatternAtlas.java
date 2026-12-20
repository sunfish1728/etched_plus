package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.*;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.*;
import net.minecraft.client.resources.metadata.animation.*;
import net.minecraft.resources.ResourceLocation;
import java.util.*;

public final class PatternAtlas {
    private static final int MAX_DIM = 256;
    private static final long MAX_TOTAL_BYTES = 16L * 1024 * 1024;
    private static final Map<String,String> BASES=Map.of(
            "puck","etched_plus:item/vinyl_puck_tint",
            "rough","etched_plus:item/rough_vinyl_disc_tint",
            "blank","etched:item/blank_music_disc",
            "etched","etched:item/etched_music_disc",
            "top","etched_plus:etching/disc_top");
    private static final ResourceLocation MARBLE_MASK=new ResourceLocation("etched_plus","vinyl_pattern/disc/marble");
    private static final ResourceLocation BLOCKS_MARKER=new ResourceLocation("minecraft","block/stone");
    private static final Set<ResourceLocation> BASE_IDS=BASES.values().stream()
            .map(ResourceLocation::new)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    private static volatile boolean ready;

    public static boolean ready() { return ready; }

    private static ResourceLocation id(String shape,VinylPattern pattern,boolean clear) {
        return new ResourceLocation("etched_plus","shaded/"+shape+"/"+pattern.id()+(clear?"_clear":""));
    }
    public static TextureAtlasSprite sprite(String shape,VinylData.Layer layer) {
        return Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS)
                .apply(id(shape,layer.pattern(),layer.clear()));
    }
    // Called before mipmaps and packing. Only create derived sprites in the atlas containing our masks.
    // Reset ready if the blocks atlas itself lacks our marble mask so reloads cannot leave it stale.
    public static List<SpriteContents> shade(List<SpriteContents> input) {
        boolean hasMarble=false,hasBlocksMarker=false;
        for (var s:input) {
            var name=s.name();
            if (name.equals(MARBLE_MASK)) { hasMarble=true; break; }
            if (name.equals(BLOCKS_MARKER) || BASE_IDS.contains(name)) hasBlocksMarker=true;
        }
        if (!hasMarble) {
            if (hasBlocksMarker) ready=false;
            return input;
        }
        var created=new ArrayList<SpriteContents>();
        try {
            var sprites=new HashMap<ResourceLocation,SpriteContents>();
            for (var s:input) sprites.put(s.name(),s);
            long usedBytes=0;
            boolean skippedLimit=false;
            boolean skippedCollision=false;
            for (var entry:BASES.entrySet()) {
                String shape=entry.getKey();
                var base=sprites.get(new ResourceLocation(entry.getValue()));
                if (base==null || base.width()<=0 || base.height()<=0) continue;
                String family=shape.equals("puck") || shape.equals("top")?shape:"disc";
                for (var pattern:VinylPattern.values()) {
                    var mask=sprites.get(new ResourceLocation("etched_plus","vinyl_pattern/"+family+"/"+pattern.id()));
                    if (mask==null) continue;
                    int w=mask.width(),h=mask.height();
                    if (w<=0 || h<=0 || w>MAX_DIM || h>MAX_DIM) {
                        skippedLimit=true;
                        continue;
                    }
                    long bytes=(long)w*h*4L;
                    for (boolean clear:List.of(false,true)) {
                        var target=id(shape,pattern,clear);
                        if (sprites.containsKey(target)) {
                            skippedCollision=true;
                            continue;
                        }
                        if (usedBytes+bytes>MAX_TOTAL_BYTES) {
                            skippedLimit=true;
                            continue;
                        }
                        var image=new NativeImage(w,h,false);
                        SpriteContents contents=null;
                        try {
                            var baseImg=base.getOriginalImage();
                            var maskImg=mask.getOriginalImage();
                            for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
                                int pixel=baseImg.getPixelRGBA(x*base.width()/w,y*base.height()/h);
                                int grey=((pixel&255)+(pixel>>8&255)+(pixel>>16&255))/3;
                                int alpha=maskImg.getPixelRGBA(x,y)>>>24;
                                if (clear) alpha=alpha*160/255;
                                image.setPixelRGBA(x,y,(alpha<<24)|grey*0x010101);
                            }
                            contents=new SpriteContents(target,new FrameSize(w,h),image,AnimationMetadataSection.EMPTY);
                            created.add(contents);
                            sprites.put(target,contents);
                            usedBytes+=bytes;
                        } finally {
                            if (contents==null) image.close();
                        }
                    }
                }
            }
            if (skippedLimit)
                com.mojang.logging.LogUtils.getLogger().warn("Etched Plus skipped oversized pattern sprites (limit {}px / {} MiB)",MAX_DIM,MAX_TOTAL_BYTES/(1024*1024));
            if (skippedCollision)
                com.mojang.logging.LogUtils.getLogger().warn("Etched Plus skipped conflicting pattern sprite names");
            if (created.isEmpty()) {
                ready=false;
                return input;
            }
            var output=new ArrayList<SpriteContents>(input.size()+created.size());
            output.addAll(input);
            output.addAll(created);
            ready=true;
            return output;
        } catch (Throwable failure) {
            for (var s:created) {
                try { s.close(); } catch (Throwable ignored) {}
            }
            ready=false;
            com.mojang.logging.LogUtils.getLogger().warn("Etched Plus pattern atlas generation failed; patterns disabled",failure);
            return input;
        }
    }
}
