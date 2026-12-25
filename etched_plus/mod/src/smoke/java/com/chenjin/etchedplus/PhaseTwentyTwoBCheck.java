package com.chenjin.etchedplus;

import java.nio.file.*;
import java.util.*;
import static com.chenjin.etchedplus.AudioStore.Action.*;

public final class PhaseTwentyTwoBCheck {
    private static AudioStore store;
    private static long later=System.currentTimeMillis()+32*AudioStore.DAY;
    private static AudioStore.Summary run(AudioStore.Action action) {
        return store.cleanup(action,1,30,30,null,Set.of(),later).join();
    }

    public static void main(String[] args) throws Exception {
        assert Config.UNUSED.getDefault()==0 && Config.TRASH.getDefault()==30;
        assert UsageNet.allow(null,1) && !UsageNet.allow(null,2) && UsageNet.allow(null,250000001);
        Path dir=Files.createTempDirectory(Files.createDirectories(Path.of("build/checks").toAbsolutePath()),"cleanup-");
        var input=Path.of("src/smoke/resources/native.mp3").toAbsolutePath();
        store=new AudioStore(dir);
        var owner=UUID.randomUUID();
        var entry=store.add(input,"Test",Files.size(input),new AudioStore.Source("id","url","title","artist"),null,owner,Files.size(input)).join();
        var hash=entry.hash();
        store.stop();
        // Simulate a pre-usage world with very old entries and no migration marker.
        var index=dir.resolve("index.json");
        var json=com.google.gson.JsonParser.parseString(Files.readString(index)).getAsJsonArray();
        var old=json.get(0).getAsJsonObject();
        old.remove("trashedAt");
        old.addProperty("addedTime",1);
        Files.writeString(index,json.toString());
        Files.delete(dir.resolve("usage-v1"));
        store=new AudioStore(dir);
        assert store.cleanup(DAILY,1,1,30,null,Set.of(),System.currentTimeMillis()).join().count()==0;
        assert store.cleanup(PREVIEW,1,1,30,null,Set.of(),System.currentTimeMillis()).join().count()==1;
        store.request(hash).join();
        assert store.cleanup(PREVIEW,1,1,30,null,Set.of(),System.currentTimeMillis()).join().count()==0;
        assert store.cleanup(PREVIEW,1,30,30,null,Set.of(hash),later).join().count()==0;
        assert run(PREVIEW).bytes()==entry.size();
        assert store.cleanup(CONFIRM,2,30,30,null,Set.of(),later).join()==null;
        long first=store.snapshot().get(hash).lastUse()+1;
        store.played(hash,first);
        assert run(CONFIRM).count()==0;
        assert run(PREVIEW).count()==1;
        var previewed=store.snapshot().get(hash);
        store.alias(hash,"id","second-id").join();
        assert store.snapshot().get(hash)!=previewed;
        store.played(hash,first+599999);
        run(STATUS);
        assert store.snapshot().get(hash).lastUse()==first;
        assert run(CONFIRM).count()==1;
        assert store.request(hash).join().trashedAt()==0;
        var lease=store.requestLeased(hash,entry.size()).join();
        assert run(DAILY).count()==0;
        store.release(lease);
        assert run(PREVIEW).count()==1 && run(CONFIRM).count()==1;
        assert store.used(null)==0 && store.used(owner)==0;
        Path active=store.file(entry), trash=dir.resolve("trash").resolve(entry.name());
        assert Files.mismatch(input,trash)==-1;
        assert store.online("id").hash().equals(hash) && store.used(owner)==entry.size();
        // A damaged file is a miss, so importing the video again repairs it.
        Files.write(active,new byte[5]);
        assert store.online("id")==null && store.snapshot().containsKey(hash);
        store.add(input,"Test",Files.size(input),new AudioStore.Source("id","url","title","artist")).join();
        assert Files.mismatch(input,active)==-1 && store.online("id").hash().equals(hash);
        store.stop();
        Files.move(active,trash);
        store=new AudioStore(dir);
        assert run(STATUS).count()==1;
        assert store.add(input,"Test",1).join().trashedAt()==0;
        assert run(DAILY).count()==1;
        store.stop();
        Files.move(trash,active);
        store=new AudioStore(dir);
        assert run(STATUS).count()==0;
        assert run(DAILY).count()==1;
        assert store.request(hash).join().trashedAt()==0;
        assert run(DAILY).count()==1;
        assert store.cleanup(RESTORE,1,30,30,hash,Set.of(),later).join().count()==1;
        assert run(DAILY).count()==1;
        assert store.cleanup(RESTORE,1,30,30,"all",Set.of(),later).join().count()==1;
        assert run(DAILY).count()==1;
        later+=29*AudioStore.DAY;
        assert run(DAILY).purged()==0;
        later+=AudioStore.DAY;
        assert run(DAILY).purged()==1 && store.snapshot().isEmpty() && Files.notExists(trash);
        store.stop();
        checkStreamHook();
        recovery(dir,input,owner);
        System.out.println("Phase 22b cleanup checks passed");
    }

    // A SoundCache hit supplies a plain file stream and never touches LocalUrl.
    // Check the shared stream hook reads OnlineSound's original URL after claiming it.
    private static void checkStreamHook() throws Exception {
        var node=new org.objectweb.asm.tree.ClassNode();
        try (var in=PhaseTwentyTwoBCheck.class.getResourceAsStream("mixin/OnlineAudioMixin.class")) {
            new org.objectweb.asm.ClassReader(in).accept(node,0);
        }
        var hook=node.methods.stream().filter(m->m.name.equals("etchedPlus$claim")).findFirst().orElseThrow();
        var calls=new ArrayList<String>();
        for (var insn:hook.instructions)
            if (insn instanceof org.objectweb.asm.tree.MethodInsnNode call) calls.add(call.name);
        assert calls.contains("claimPlayback") && calls.indexOf("getURL")>calls.indexOf("claimPlayback")
                && calls.indexOf("opened")>calls.indexOf("getURL");
    }

    private static void recovery(Path dir,Path input,UUID owner) throws Exception {
        store=new AudioStore(dir);
        var source=new AudioStore.Source("id","url","title","artist");
        long size=Files.size(input);
        var entry=store.add(input,"Test",size,source).join();
        String hash=entry.hash(), url=PlusSource.url(hash,entry.ext());
        assert hash.equals(UsageNet.playbackHash(url)) && UsageNet.playbackHash("https://example.org")==null;
        Path active=store.file(entry), trash=dir.resolve("trash").resolve(entry.name());
        assert run(DAILY).count()==1;
        long before=store.snapshot().get(hash).lastUse();
        store.played(hash,later+AudioStore.DAY);
        store.played(hash,later+AudioStore.DAY+1);
        assert run(STATUS).count()==1 && store.used(null)==0 && Files.notExists(active);
        assert store.snapshot().get(hash).lastUse()==before;
        assert store.snapshot().get(hash).trashedAt()==later+AudioStore.DAY;
        assert store.cleanup(DAILY,1,30,30,null,Set.of(),later+30*AudioStore.DAY).join().purged()==0;
        Files.delete(trash);
        assert store.online("id")==null && store.snapshot().isEmpty();
        assert store.add(input,"Test",size,source).join().hash().equals(hash);
        assert run(DAILY).count()==1;
        store.stop();
        Files.delete(trash);
        store=new AudioStore(dir);
        assert store.add(input,"Test",size,source).join().hash().equals(hash);
        assert run(DAILY).count()==1;
        Files.delete(trash);
        AudioStore.IO.submit(()->{
            var uploads=new Uploads(store,dir.resolve("tmp"));
            uploads.clean();
            var policy=new Uploads.Policy(true,0,size,List.of("mp3"),size,0,size,1);
            assert uploads.begin(owner,owner,"artist",0,policy,1,"test.mp3",size,hash,1)==null;
            var data=Files.readAllBytes(input);
            for (int i=0;i<data.length;i+=Network.UPLOAD_BYTES) {
                var bytes=Arrays.copyOfRange(data,i,Math.min(data.length,i+Network.UPLOAD_BYTES));
                uploads.append(owner,owner,0,policy,new AudioChunk(1,hash,size,i,bytes),2);
            }
            return null;
        }).get();
        assert store.used(owner)==size && store.online("id")==null;
        var other=store.add(input.resolveSibling("native.wav"),"Other",AudioFiles.MAX).join();
        assert run(PREVIEW).count()==2;
        boolean windows=System.getProperty("os.name").startsWith("Windows");
        if (!windows) Files.createDirectory(trash);
        try (var lock=windows ? Files.newByteChannel(active,StandardOpenOption.READ,
                com.sun.nio.file.ExtendedOpenOption.NOSHARE_DELETE) : null) {
            var moved=run(CONFIRM);
            assert moved.count()==1 && moved.failed()==1 && Files.exists(active);
        }
        if (!windows) Files.delete(trash);
        assert run(DAILY).count()==1;
        EtchedPlus.store=store;
        try {
            if (windows) try (var lock=Files.newByteChannel(trash,StandardOpenOption.READ,
                    com.sun.nio.file.ExtendedOpenOption.NOSHARE_DELETE)) {
                try { PlusSource.verify(url).join(); throw new AssertionError("Accepted locked trash"); }
                catch (java.util.concurrent.CompletionException expected) {}
                assert store.snapshot().get(hash).trashedAt()>0;
            }
            Files.write(trash,new byte[]{1});
            try { PlusSource.verify(url).join(); throw new AssertionError("Accepted wrong size"); }
            catch (java.util.concurrent.CompletionException expected) {}
            var restored=store.cleanup(RESTORE,1,30,30,"all",Set.of(),later).join();
            assert restored.count()==1 && restored.failed()==1 && Files.exists(store.file(other));
            store.stop();
            store=new AudioStore(dir);
            EtchedPlus.store=store;
            assert run(STATUS).count()==1 && store.snapshot().get(hash).trashedAt()>0;
            Files.copy(input,trash,StandardCopyOption.REPLACE_EXISTING);
            try { PlusSource.verify(PlusSource.url(hash,"wav")).join(); throw new AssertionError("Wrong extension"); }
            catch (java.util.concurrent.CompletionException expected) {}
            assert Files.exists(trash) && Files.notExists(active);
            var gate=new java.util.concurrent.CompletableFuture<Void>();
            AudioStore.submit(gate::join);
            var pending=PlusSource.verify(url);
            try { assert !pending.isDone(); } finally { gate.complete(null); }
            assert pending.join().trashedAt()==0 && Files.exists(active);
        } finally { EtchedPlus.store=null; store.stop(); }
    }
}
