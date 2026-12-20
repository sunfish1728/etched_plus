package com.chenjin.etchedplus;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import java.util.UUID;

/** Saved stacks include Etched NBT and Forge capabilities, independent of menu lifetime. */
record JobData(long position, UUID owner, String name, long start, int ticks,
               int primary,int secondary,int discColor,String track,
               CompoundTag result, CompoundTag disc, CompoundTag label) {
    CompoundTag save() {
        var n=new CompoundTag();
        n.putLong("pos",position);
        n.putUUID("owner",owner);
        n.putString("name",name);
        n.putLong("start",start);
        n.putInt("ticks",ticks);
        n.putInt("primary",primary);
        n.putInt("secondary",secondary);
        n.putInt("color",discColor);
        n.putString("track",track);
        n.put("result",result);
        n.put("disc",disc);
        n.put("label",label);
        return n;
    }
    JobData withStart(long newStart) {
        return new JobData(position,owner,name,newStart,ticks,primary,secondary,discColor,track,result,disc,label);
    }
    /** Tolerant reader: missing or mistyped fields get safe values. Throws only when the job cannot be located at all. */
    static JobData read(CompoundTag n) {
        if (!n.contains("pos",Tag.TAG_LONG)) throw new IllegalArgumentException("etching job without position");
        UUID owner=n.hasUUID("owner") ? n.getUUID("owner") : new UUID(0,0);
        int ticks=n.contains("ticks",Tag.TAG_ANY_NUMERIC) ? Math.max(1,Math.min(72000,n.getInt("ticks"))) : 400;
        return new JobData(n.getLong("pos"),owner,n.getString("name"),n.getLong("start"),
                ticks,n.getInt("primary"),n.getInt("secondary"),n.getInt("color"),n.getString("track"),
                compound(n,"result"),compound(n,"disc"),compound(n,"label"));
    }
    private static CompoundTag compound(CompoundTag n,String key) {
        return n.contains(key,Tag.TAG_COMPOUND) ? n.getCompound(key) : new CompoundTag();
    }
}
