package com.chenjin.etchedplus;

import net.minecraft.nbt.CompoundTag;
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
    static JobData read(CompoundTag n) {
        return new JobData(n.getLong("pos"),n.getUUID("owner"),n.getString("name"),n.getLong("start"),
                n.getInt("ticks"),n.getInt("primary"),n.getInt("secondary"),n.getInt("color"),n.getString("track"),
                n.getCompound("result"),n.getCompound("disc"),n.getCompound("label"));
    }
}
