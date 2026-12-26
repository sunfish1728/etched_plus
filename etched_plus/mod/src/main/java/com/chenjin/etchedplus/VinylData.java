package com.chenjin.etchedplus;

import net.minecraft.nbt.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ItemLike;

import java.util.*;

public record VinylData(String kind, int color, List<Layer> layers) {
    public record Layer(VinylPattern pattern,int color,boolean clear) {
        public Layer { color &= 0xffffff; }
        public int tint() { return clear ? 0xe6edf0 : color; }
    }
    public VinylData { layers=List.copyOf(layers.subList(0,Math.min(6,layers.size()))); }
    private VinylData(String kind,int color) { this(kind,color,List.of()); }
    VinylData with(List<Layer> layers) { return layers.isEmpty()?this:new VinylData(kind,color,layers); }
    VinylData recycle() {
        if (layers.isEmpty()) return this;
        if (kind.equals("clear") && layers.stream().allMatch(Layer::clear)) return CLEAR;
        double[] totals=new double[3];
        for (int pixel=0;pixel<108;pixel++) {
            double remaining=1;
            for (int i=layers.size()-1;i>=0;i--) {
                var layer=layers.get(i);
                double area=layer.pattern.coverage(pixel);
                accumulate(totals,layer.color,remaining*area);
                remaining*=1-area;
            }
            accumulate(totals,color,remaining);
        }
        int rgb=0;
        for (double channel:totals) rgb=(rgb<<8)|(int)Math.round(channel/108);
        return dyed(rgb);
    }
    private static void accumulate(double[] totals,int rgb,double weight) {
        for (int i=0;i<3;i++) totals[i]+=((rgb>>(16-i*8))&255)*weight;
    }
    static final String KEY = "etched_plus:vinyl";
    public static final VinylData BLACK = new VinylData("black",0x1d1d21);
    static final VinylData CLEAR = new VinylData("clear",0xe6edf0);
    static final int DEFAULT_DISC = 0x515151;

    static final int WHITE = 0xf9fffe;
    // A dye mix landing exactly on vanilla black dye is carbon black (kind black), never "dyed".
    static VinylData dyed(int color) {
        int rgb=color & 0xffffff;
        return rgb==BLACK.color?BLACK:new VinylData("dyed",rgb);
    }
    static final VinylData SAMPLE=dyed(0xb02e26);
    // Dyed pellets without a stored vinyl key (give command, other mods, old worlds) count as white dye.
    static VinylData pellet(ItemStack stack) {
        var tag=stack.getTag();
        return tag==null || !tag.contains(KEY)?dyed(WHITE):read(tag);
    }
    static VinylData read(CompoundTag tag) {
        if (tag==null) return BLACK;
        var vinyl=tag.getCompound(KEY);
        var base=switch (vinyl.getString("kind")) {
            case "clear" -> CLEAR;
            case "dyed" -> dyed(vinyl.contains("color",Tag.TAG_ANY_NUMERIC)?vinyl.getInt("color"):WHITE);
            default -> BLACK; // includes legacy base=black
        };
        var tags=vinyl.getList("layers",Tag.TAG_COMPOUND);
        var layers=new ArrayList<Layer>();
        for (int i=0;i<Math.min(6,tags.size());i++) {
            var entry=tags.getCompound(i);
            for (var pattern:VinylPattern.values())
                if (entry.getString("pattern").equals("etched_plus:"+pattern.id()))
                    layers.add(new Layer(pattern,entry.getInt("color"),entry.getBoolean("clear")));
        }
        return base.with(layers);
    }
    CompoundTag encode() {
        var data=new CompoundTag();
        data.putString("kind",kind);
        if (kind.equals("dyed")) data.putInt("color",color);
        var tags=new ListTag();
        for (var layer:layers) {
            var tag=new CompoundTag();
            tag.putString("pattern","etched_plus:"+layer.pattern.id());
            tag.putInt("color",layer.color);
            tag.putBoolean("clear",layer.clear);
            tags.add(tag);
        }
        data.put("layers",tags);
        return data;
    }
    static CompoundTag copy(CompoundTag source) {
        var data=body(source).encode();
        if (source!=null && source.contains(KEY)) {
            var layers=source.getCompound(KEY).get("layers");
            if (layers instanceof ListTag list && list.size()<=6) data.put("layers",list.copy());
        }
        return data;
    }
    // Plain black with no layers is the implicit default: the key is never written, so items stack with native ones.
    static boolean plain(CompoundTag data) {
        return data.getString("kind").equals("black") && !(data.get("layers") instanceof ListTag l && !l.isEmpty());
    }
    static void write(ItemStack stack,CompoundTag data) {
        if (plain(data)) {
            if (stack.hasTag()) {
                stack.removeTagKey(KEY);
                if (stack.getTag().isEmpty()) stack.setTag(null);
            }
        } else stack.getOrCreateTag().put(KEY,data);
    }
    ItemStack stack(ItemLike item,int count) {
        var result=new ItemStack(item,count);
        write(result,encode());
        return result;
    }
    // dyed_vinyl_pellets need the key even for black, because a missing key means white there.
    ItemStack pellets(ItemLike item,int count) {
        var result=new ItemStack(item,count);
        result.getOrCreateTag().put(KEY,encode());
        return result;
    }
    static ItemStack make(ItemLike item, ItemStack source) {
        var result=new ItemStack(item);
        write(result,copy(source.getTag()));
        return result;
    }
    int seconds(int black,int other) { return kind.equals("black")?black:other; }
    static ItemStack blank(ItemLike item,ItemStack source) {
        var result=make(item,source);
        var data=read(result.getTag());
        if (data.kind.equals("dyed")) result.getOrCreateTagElement("display").putInt("color",data.color);
        return result;
    }
    // Label colours never contribute.
    public static VinylData body(CompoundTag tag) {
        if (tag==null) return BLACK;
        var data=read(tag);
        var display=tag.getCompound("display");
        if (display.contains("color",Tag.TAG_ANY_NUMERIC)) // a re-dyed disc: the player's colour wins
            return dyed(display.getInt("color")).with(data.layers);
        if (tag.contains(KEY)) return data;
        int rgb=tag.contains("DiscColor")?tag.getInt("DiscColor"):
                tag.contains("PrimaryColor")?tag.getInt("PrimaryColor"):DEFAULT_DISC;
        return rgb==DEFAULT_DISC?BLACK:dyed(rgb);
    }
    public static void etch(ItemStack input,ItemStack output) {
        if (output.isEmpty()) return;
        var data=body(input.getTag());
        var tag=output.getOrCreateTag();
        write(output,data.encode());
        tag.putInt("DiscColor",data.kind.equals("black")?DEFAULT_DISC:data.color);
    }
    static int animation(CompoundTag result,int fallback) {
        var data=body(result);
        if (data.kind.equals("clear")) return 0xa0000000 | data.color;
        return data.kind.equals("black")?fallback & 0xffffff:data.color;
    }
}
