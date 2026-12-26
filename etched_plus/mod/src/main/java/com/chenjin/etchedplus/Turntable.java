package com.chenjin.etchedplus;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.world.item.*;

/** Presentation only. Never deserialize a real jukebox inventory on the client. */
public record Turntable(ItemStack disc,boolean playing,long elapsed,int length) {
    public interface View { TurntableMotion etchedPlus$turntable(); }
    static final String KEY="etched_plus:turntable";

    static CompoundTag appearance(CompoundTag source) {
        var tag=new CompoundTag();
        tag.put(VinylData.KEY,VinylData.body(source).encode());
        if (source!=null) {
            for (String key:new String[]{"Pattern","SecondaryColor"})
                if (source.contains(key,Tag.TAG_ANY_NUMERIC)) tag.putInt(key,source.getInt(key));
            var label=source.getCompound("LabelColor");
            var colors=new CompoundTag();
            for (String key:new String[]{"Primary","Secondary"})
                if (label.contains(key,Tag.TAG_ANY_NUMERIC)) colors.putInt(key,label.getInt(key));
            tag.put("LabelColor",colors);
        }
        return tag;
    }

    public static CompoundTag update(ItemStack stack,boolean playing,long elapsed) {
        var root=new CompoundTag();
        var data=new CompoundTag();
        root.put(KEY,data);
        if (stack.isEmpty()) return root;
        var id=BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        if (id.length()>256) return root;
        var item=new CompoundTag();
        item.putString("id",id);
        item.putByte("Count",(byte)1);
        var tag=stack.getTag();
        int length=0;
        if (stack.getItem() instanceof RecordItem record) {
            length=record.getLengthInTicks();
        } else {
            item.put("tag",appearance(tag));
            if (tag!=null) {
                var records=tag.getList("Records",Tag.TAG_COMPOUND);
                if (records.isEmpty()) {
                    length=duration(tag);
                } else {
                    // Etched album covers hold up to nine stacks. Never load nested
                    // stack data or forward it to the client.
                    boolean known=true;
                    for (int i=0;i<Math.min(9,records.size());i++) {
                        var entry=records.getCompound(i);
                        if (entry.getByte("Count")<=0) continue;
                        var inner=entry.getCompound("tag");
                        int part=duration(inner);
                        if (part<=0 || part>Integer.MAX_VALUE-length) known=false;
                        else length+=part;
                    }
                    if (!known) length=0;
                }
            }
        }
        data.put("disc",item);
        data.putBoolean("playing",playing);
        data.putLong("elapsed",Math.max(0,elapsed));
        if (length>0) data.putInt("length",length);
        return root;
    }

    private static int duration(CompoundTag tag) {
        var list=tag.getList("Music",Tag.TAG_COMPOUND);
        if (list.size()>64) return 0;
        int length=0;
        for (int i=0;i<Math.max(1,list.size());i++) {
            String url=(list.isEmpty()?tag.getCompound("Music"):list.getCompound(i)).getString("Url");
            int ticks=url.isEmpty() || url.length()>2048?0:DiscMusic.known(url);
            if (ticks<=0 || ticks>Integer.MAX_VALUE-length) return 0;
            length+=ticks;
        }
        return length;
    }

    public static Turntable read(CompoundTag root) {
        var data=root.getCompound(KEY);
        var item=data.getCompound("disc");
        var stack=item.isEmpty()?ItemStack.EMPTY:ItemStack.of(item);
        return new Turntable(stack,data.getBoolean("playing"),Math.max(0,data.getLong("elapsed")),
                Math.max(0,data.getInt("length")));
    }
}
