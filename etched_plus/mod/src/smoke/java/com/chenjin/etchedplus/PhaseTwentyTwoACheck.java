package com.chenjin.etchedplus;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import static com.chenjin.etchedplus.EtchRules.*;
import static com.chenjin.etchedplus.EtchRules.Stage.*;

public final class PhaseTwentyTwoACheck {
    public static void main(String[] args) {
        for (var stage:Stage.values()) {
            assert !keep(stage,0,false);
            assert keep(stage,0,true)==(stage!=IDLE && stage!=FAILED);
        }
        assert keep(READY,2_000_000_000L,true);
        assert !keep(READY,2_000_000_001L,true);
        assert keep(DOWNLOADING,5_000_000_000L,true);
        assert decide(true,true,true,VERIFYING)==Wait.HOLD;
        assert decide(false,true,true,READY)==Wait.HOLD;
        assert decide(true,true,true,READY)==Wait.START;
        assert decide(true,true,true,FAILED)==Wait.REFUND;
        assert decide(false,true,false,READY)==Wait.REFUND; // logout
        assert decide(true,false,true,READY)==Wait.REFUND; // replacement

        var jobs=new EtchJobs();
        var pos=new BlockPos(1,2,3);
        var disc=new CompoundTag();
        disc.putString("id","etched:blank_music_disc");
        var label=new CompoundTag();
        label.putString("id","etched:music_label");
        var job=new JobData(pos.asLong(),UUID.randomUUID(),"owner",0,1,0,0,0,"",new CompoundTag(),disc,label);
        assert !jobs.saveWaiting(pos,job,()->false);
        assert !jobs.busy(pos) && jobs.save(new CompoundTag()).getList("jobs",Tag.TAG_COMPOUND).isEmpty();
        var saved=new CompoundTag();
        assert jobs.saveWaiting(pos,job,()->{
            jobs.save(saved);
            return true;
        });
        var entry=saved.getList("jobs",Tag.TAG_COMPOUND).getCompound(0);
        assert entry.hasUUID("delivery") && entry.getInt("stage")==2;
        assert JobData.read(entry).equals(job);
        // Cancellation, stopping and crash recovery all leave the same stable refund.
        assert EtchJobs.read(saved).save(new CompoundTag()).equals(saved);
        var started=new JobData(job.position(),job.owner(),job.name(),123,400,1,2,3,"test",disc,disc,label);
        assert !jobs.promote(pos,started,()->false);
        assert jobs.save(new CompoundTag()).equals(saved);
        assert jobs.promote(pos,started,()->true);
        var result=jobs.save(new CompoundTag()).getList("jobs",Tag.TAG_COMPOUND).getCompound(0);
        assert result.getInt("stage")==0 && JobData.read(result).equals(started);
        assert result.getUUID("delivery").equals(entry.getUUID("delivery"));
        entry.putInt("stage",3);
        assert EtchJobs.read(saved).save(new CompoundTag()).equals(saved);
        System.out.println("Background etching rules and refund checkpoints passed");
    }
}
