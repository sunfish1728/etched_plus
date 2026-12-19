package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.*;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.*;
import net.minecraft.client.resources.metadata.animation.*;
import net.minecraft.resources.ResourceLocation;
import java.util.*;

public final class PatternAtlas {
    private static final Map<String,String> BASES=Map.of(
            "puck","etched_plus:item/vinyl_puck_tint",
            "rough","etched_plus:item/rough_vinyl_disc_tint",
            "blank","etched:item/blank_music_disc",
            "etched","etched:item/etched_music_disc",
            "top","etched_plus:etching/disc_top");

    private static ResourceLocation id(String shape,VinylPattern pattern,boolean clear) {
        return new ResourceLocation("etched_plus","shaded/"+shape+"/"+pattern.id()+(clear?"_clear":""));
    }
    public static TextureAtlasSprite sprite(String shape,VinylData.Layer layer) {
        return Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS)
                .apply(id(shape,layer.pattern(),layer.clear()));
    }
    // Called before mipmaps and packing. Only create derived sprites in the atlas containing our masks.
    public static List<SpriteContents> shade(List<SpriteContents> input) {
        if (input.stream().noneMatch(s->s.name().equals(new ResourceLocation("etched_plus:vinyl_pattern/disc/marble"))))
            return input;
        var sprites=new HashMap<ResourceLocation,SpriteContents>();
        for (var s:input) sprites.put(s.name(),s);
        var output=new ArrayList<>(input);
        BASES.forEach((shape,path)->{
            var base=sprites.get(new ResourceLocation(path));
            if (base==null) return;
            String family=shape.equals("puck") || shape.equals("top")?shape:"disc";
            for (var pattern:VinylPattern.values()) {
                var mask=sprites.get(new ResourceLocation("etched_plus","vinyl_pattern/"+family+"/"+pattern.id()));
                if (mask==null) continue;
                for (boolean clear:List.of(false,true)) {
                    int w=mask.width(),h=mask.height();
                    var image=new NativeImage(w,h,false);
                    for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
                        int pixel=base.getOriginalImage().getPixelRGBA(x*base.width()/w,y*base.height()/h);
                        int grey=((pixel&255)+(pixel>>8&255)+(pixel>>16&255))/3;
                        int alpha=mask.getOriginalImage().getPixelRGBA(x,y)>>>24;
                        if (clear) alpha=alpha*160/255;
                        image.setPixelRGBA(x,y,(alpha<<24)|grey*0x010101);
                    }
                    output.add(new SpriteContents(id(shape,pattern,clear),new FrameSize(w,h),image,AnimationMetadataSection.EMPTY));
                }
            }
        });
        return output;
    }
}
