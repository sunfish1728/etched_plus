package com.chenjin.etchedplus;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.logging.LogUtils;
import gg.moonflower.etched.common.blockentity.RadioBlockEntity;
import java.util.*;
import java.util.regex.Pattern;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import static com.chenjin.etchedplus.AudioStore.Action.*;
import static net.minecraft.commands.Commands.*;
import static com.chenjin.etchedplus.DiscCommands.message;

public final class Cleanup {
    private static final Set<RadioBlockEntity> radios = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Pattern STORED = Pattern.compile(Pattern.quote(PlusSource.PREFIX)+"([0-9a-fA-F]{64})[.]");

    public static synchronized void observe(RadioBlockEntity radio) { radios.add(radio); }

    private static void collect(Set<String> hashes,String text) {
        if (text==null) return;
        var m=STORED.matcher(text);
        while (m.find()) hashes.add(m.group(1).toLowerCase(Locale.ROOT));
    }

    // Server thread only. EtchJobs is already loaded by its level tick listener.
    private static Set<String> protectedHashes(MinecraftServer server) {
        Set<String> hashes=new HashSet<>();
        for (var level:server.getAllLevels()) {
            var jobs=EtchJobs.get(level).save(new CompoundTag()).getList("jobs",10);
            for (var job:jobs) collect(hashes,job.toString());
        }
        synchronized (Cleanup.class) {
            for (var radio:radios)
                if (!radio.isRemoved() && radio.getLevel() instanceof ServerLevel level && level.getServer()==server)
                    collect(hashes,radio.getUrl());
        }
        return hashes;
    }

    static void tick(MinecraftServer server,AudioStore store) {
        if (System.nanoTime()-store.nextCleanup<0) return;
        store.nextCleanup=System.nanoTime()+AudioStore.DAY*1_000_000L;
        int days=Config.UNUSED.get();
        if (days==0 && store.snapshotHasNoTrash()) return;
        store.cleanup(DAILY,null,days,Config.TRASH.get(),null,protectedHashes(server),System.currentTimeMillis())
                .whenComplete((r,error)->{
                    if (error!=null) LogUtils.getLogger().warn("Audio cleanup failed",error);
                });
    }

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return literal("cleanup").requires(s->s.hasPermission(2))
                .executes(c->run(c.getSource(),PREVIEW,0,null))
                .then(argument("days",IntegerArgumentType.integer(1,36500))
                        .executes(c->run(c.getSource(),PREVIEW,IntegerArgumentType.getInteger(c,"days"),null)))
                .then(literal("confirm").executes(c->run(c.getSource(),CONFIRM,0,null)))
                .then(literal("status").executes(c->run(c.getSource(),STATUS,0,null)))
                .then(literal("restore").then(argument("hash",StringArgumentType.word())
                        .executes(c->run(c.getSource(),RESTORE,0,StringArgumentType.getString(c,"hash").toLowerCase(Locale.ROOT)))));
    }

    private static int run(CommandSourceStack s,AudioStore.Action action,int days,String hash) {
        var store=EtchedPlus.store;
        if (store==null || hash!=null && !hash.equals("all") && !AudioFiles.HASH.matcher(hash).matches())
            return DiscCommands.fail(s,"invalid");
        int configured=Config.UNUSED.get(), retention=Config.TRASH.get();
        int age=days>0 ? days : configured>0 ? configured : 30;
        Object owner=s.source;
        var protectedNow=action==STATUS || action==RESTORE ? Set.<String>of() : protectedHashes(s.getServer());
        store.cleanup(action,owner,age,retention,hash,protectedNow,System.currentTimeMillis())
                .whenComplete((r,error)->s.getServer().execute(()->{
                    if (store!=EtchedPlus.store) return;
                    if (error!=null) {
                        LogUtils.getLogger().warn("Audio cleanup failed",error);
                        DiscCommands.fail(s,"failed");
                    } else if (r==null) DiscCommands.fail(s,"expired");
                    else s.sendSuccess(()->switch(action) {
                        case STATUS -> message("status",r.count(),r.bytes(),configured,retention);
                        case PREVIEW -> message("preview",age,r.count(),r.bytes(),String.join(", ",r.titles()),r.failed());
                        case RESTORE -> message("restored",r.count(),r.bytes(),r.failed());
                        default -> message("moved",r.count(),r.bytes(),r.failed());
                    },false);
                }));
        return 1;
    }
}
