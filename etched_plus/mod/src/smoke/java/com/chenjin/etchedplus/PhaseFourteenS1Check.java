package com.chenjin.etchedplus;

import net.minecraft.nbt.*;
import static com.chenjin.etchedplus.PressRules.*;

/** Wire as a plain main() task (like PhaseFourteenCheck). Covers M15 and M20 pure logic. */
public class PhaseFourteenS1Check {
    public static void main(String[] args) {
        var n=new CompoundTag();
        var good=new JobData(7,java.util.UUID.randomUUID(),"p",10,400,0,0,0,"t",n,n,n).save();
        var noOwner=good.copy();
        noOwner.remove("owner");
        noOwner.putLong("pos",9);
        var noPos=good.copy();
        noPos.remove("pos");
        var list=new ListTag();
        list.add(good);
        list.add(noOwner);
        list.add(noPos);
        var tag=new CompoundTag();
        tag.put("jobs",list);
        var read=EtchJobs.read(tag);
        var out=read.save(new CompoundTag());
        assert out.getList("jobs",Tag.TAG_COMPOUND).size()==2 : "valid jobs survive a corrupted neighbour";
        assert out.getList("quarantine",Tag.TAG_COMPOUND).size()==1 : "corrupted job is quarantined, not dropped";
        // M20: a disabled press still lets players retrieve stored contents.
        assert decideWithRetrieval(State.LOADED,Input.TAKE,0,4,false,false)==Action.TAKE;
        assert decideWithRetrieval(State.PRESSING,Input.TAKE,2,4,false,false)==Action.TAKE;
        assert decideWithRetrieval(State.FLASHED,Input.SHEARS,4,4,false,false)==Action.TRIM;
        assert decideWithRetrieval(State.EMPTY,Input.HOT,0,4,false,false)==Action.DISABLED;
        assert decideWithRetrieval(State.LOADED,Input.OTHER,0,4,false,false)==Action.DISABLED;
    }
}
