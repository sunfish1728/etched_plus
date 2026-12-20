package com.chenjin.etchedplus;

import java.io.*;
import java.nio.file.*;

public class PhaseFourteenCheck {
    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory(Path.of("build"),"phase14-");
        var store=new AudioStore(root);
        AudioStore.drain(()->{});
        assert store.reserve(70,100,false)==70;
        assert store.reserve(100,100,true)==30;
        try { store.reserve(1,100,false); throw new AssertionError(); }
        catch (IOException expected) {}
        store.release(100);
        Path file=root.resolve("online.bin");
        try {
            OnlineDownloader.capture(new ByteArrayInputStream(new byte[65536]),file,40000);
            throw new AssertionError();
        } catch (OnlineMedia.Failure expected) { assert Files.size(file)<=40000; }
        try { OnlineSource.checkDirect("http://127.0.0.1/test"); throw new AssertionError(); }
        catch (IOException expected) { assert expected.getMessage().contains("Non-public"); }
        var n=new net.minecraft.nbt.CompoundTag();
        var job=new JobData(42,java.util.UUID.randomUUID(),"tester",10,400,0,0,0,"test",n,n,n).save();
        job.putUUID("delivery",java.util.UUID.randomUUID());
        job.putInt("stage",3);
        var jobs=new net.minecraft.nbt.ListTag();
        jobs.add(job);
        var saved=new net.minecraft.nbt.CompoundTag();
        saved.put("jobs",jobs);
        assert EtchJobs.read(saved).save(new net.minecraft.nbt.CompoundTag()).equals(saved);
        store.stop();
        assert store.request("missing").isCompletedExceptionally();
    }
}
