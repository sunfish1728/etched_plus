package com.chenjin.etchedplus;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class PhaseThreeCheck {
    interface Attempt { void run() throws IOException; }
    static void reject(Attempt action, String reason) throws IOException {
        try { action.run(); throw new AssertionError("Accepted " + reason); }
        catch (IOException ex) { assert ex.getMessage().contains(reason) : ex; }
    }

    static String hash(byte[] data) {
        return HexFormat.of().formatHex(AudioFiles.digest().digest(data));
    }

    public static void main(String[] args) throws Exception {
        var root = Files.createTempDirectory(Files.createDirectories(Path.of("build/checks")), "upload-");
        var tmp = Files.createDirectories(root.resolve("tmp"));
        Files.writeString(tmp.resolve("transfer-old.part"),"unfinished");
        var store = new AudioStore(root.resolve("audio"));
        var u = new Uploads(store,tmp);
        AudioStore.IO.submit(() -> { u.clean(); return null; }).get();
        empty(tmp);
        var player = UUID.randomUUID();
        var other = UUID.randomUUID();
        var data = Files.readAllBytes(Path.of("src/smoke/resources/native.mp3"));
        int n = data.length;
        var hash = hash(data);
        var policy = new Uploads.Policy(true,1,n,List.of("mp3","wav"),n,10,n*2,1);
        var open = new Uploads.Policy(true,1,n,List.of("mp3","wav"),n,0,n*2,1);
        reject(() -> u.begin(u,player,"A",0,open,1,"x.mp3",n,hash,0),"permission");
        reject(() -> u.begin(u,player,"A",1,open,1,"x.mp3",Long.MAX_VALUE,hash,0),"size");
        reject(() -> u.begin(u,player,"A",1,open,1,"x.exe",n,hash,0),"extension");
        for (var bad : List.of(new AudioChunk(1,hash,n,1,new byte[1]),
                new AudioChunk(1,hash,n-1,0,new byte[1]),new AudioChunk(1,hash,n,0,new byte[0]),
                new AudioChunk(1,hash,n,0,new byte[Network.UPLOAD_BYTES+1]))) {
            u.begin(u,player,"A",1,open,1,"x.mp3",n,hash,0);
            reject(() -> u.append(u,player,1,open,bad,1),"Invalid");
            empty(tmp);
        }
        u.begin(u,player,"A",1,open,1,"x.mp3",n,hash,0);
        var first = new AudioChunk(1,hash,n,0,new byte[1]);
        u.append(u,player,1,open,first,1);
        reject(() -> u.append(u,player,1,open,first,2),"Invalid");
        empty(tmp);
        byte[] text = "plain text renamed as music.mp3".getBytes();
        for (String h : List.of(hash,hash(text))) {
            u.begin(u,player,"A",1,open,1,"song.mp3",text.length,h,0);
            reject(() -> u.append(u,player,1,open,new AudioChunk(1,h,text.length,0,text),1),
                    h.equals(hash) ? "SHA-256" : "unsupported");
            empty(tmp);
        }
        u.begin(u,player,"A",1,open,1,"song.mp3",n,hash,0);
        reject(() -> u.begin(u,player,"A",1,open,2,"song.mp3",n,hash,1),"already");
        reject(() -> u.begin(u,other,"B",1,open,2,"song.mp3",n,hash,1),"simultaneous");
        assert u.expire(59999).isEmpty();
        assert u.expire(60000).size()==1;
        empty(tmp);
        u.begin(u,player,"A",1,open,1,"song.mp3",n,hash,61000);
        u.cancel(u,player);
        empty(tmp);
        u.begin(u,player,"A",1,open,1,"../§"+"x".repeat(90)+".wav",n,hash,62000);
        AudioStore.Entry e = null;
        for (int i=0;i<n;i+=4096) {
            e = u.append(u,player,1,open,new AudioChunk(1,hash,n,i,
                    Arrays.copyOfRange(data,i,Math.min(i+4096,n))),62001);
        }
        assert e != null && e.title().equals("x".repeat(64)) && e.artist().equals("A") && e.ext().equals("mp3");
        assert store.used(player)==n && store.used(other)==0;
        assert u.begin(u,player,"A",1,policy,2,"x.mp3",n,hash,62002).equals(e);
        assert u.begin(u,other,"B",1,policy,3,"x.mp3",n,hash,62002).equals(e);
        reject(() -> u.begin(u,player,"A",1,policy,2,"x.mp3",1,hash(text),62002),"cooldown");
        reject(() -> u.begin(u,player,"A",1,policy,2,"x.mp3",1,hash(text),72001),"quota");
        var small = new Uploads.Policy(true,0,n,List.of("mp3"),n,0,n,2);
        reject(() -> u.begin(u,other,"B",1,small,2,"x.mp3",1,hash(text),72001),"storage");
        var roomy = new Uploads.Policy(true,0,n,List.of("mp3"),n*2,0,2L*n,2);
        u.begin(u,other,"B",1,roomy,4,"x.mp3",n,hash(text),72002);

        reject(() -> u.begin(u,player,"A",1,roomy,5,"x.mp3",1,hash(text),72002),"storage");
        var off = new Uploads.Policy(false,0,n,List.of("mp3"),n*2,0,2L*n,2);
        reject(() -> u.append(u,other,1,off,new AudioChunk(4,hash(text),n,0,new byte[1]),72003),"policy");
        reject(() -> u.begin(u,other,"B",1,off,5,"x.mp3",n,hash,72003),"disabled");
        empty(tmp);
        var reload = new AudioStore(root.resolve("audio"));
        assert reload.request(hash).join().uploader().equals(player);
        assert reload.delete(hash).join() && reload.used(player)==0 && Files.notExists(store.file(e));
        empty(tmp);
        var onlyWav = new Uploads.Policy(true,0,n,List.of("wav"),n,0,n,1);
        var fresh = new Uploads(reload,tmp);
        fresh.begin(u,player,"A",1,onlyWav,7,"renamed.wav",n,hash,0);
        reject(() -> {
            for (int i=0;i<n;i+=4096)
                fresh.append(u,player,1,onlyWav,new AudioChunk(7,hash,n,i,
                        Arrays.copyOfRange(data,i,Math.min(i+4096,n))),1);
        },"Detected format");
        empty(tmp);
        System.out.println("Phase 3 upload checks passed");
    }

    static void empty(Path tmp) throws IOException {
        try (var files = Files.list(tmp)) { assert files.findAny().isEmpty(); }
    }
}

