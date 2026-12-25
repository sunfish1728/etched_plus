package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.SourceNet;
import java.util.*;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;

public final class SourceStatus {
    public enum Source { YOUTUBE, BILIBILI, BILIBILI_DIRECT, YOUTUBE_RELAY }
    public enum Health { UNKNOWN, CHECKING, OK, BACKUP_ONLY, DOWN, DISABLED }
    public record Entry(Source source,boolean enabled,Health health,String reason,String detail,long checkedAgoSeconds) {}
    public record Snapshot(List<Entry> entries,boolean canManage,boolean serverSupports,boolean checking,long receivedAt,long accepted) {
        public boolean acceptedSince(long previous) { return accepted>previous; }
        public Snapshot(List<Entry> entries,boolean canManage,boolean serverSupports,boolean checking,long receivedAt) {
            this(entries,canManage,serverSupports,checking,receivedAt,0);
        }
    }
    private static Connection peer;
    private static Snapshot latest;
    private static long next;
    private SourceStatus() {}

    private static Snapshot initial(boolean present) {
        return new Snapshot(Arrays.stream(Source.values()).map(s->new Entry(s,false,Health.UNKNOWN,"","",-1)).toList(),
                false,present,false,0);
    }
    public static Snapshot snapshot() {
        var listener=Minecraft.getInstance().getConnection();
        Connection connection=listener==null?null:listener.getConnection();
        if (latest==null || connection!=peer) {
            peer=connection;
            latest=initial(peer!=null && SourceNet.present(peer));
            next=0;
        }
        return latest;
    }
    public static void receive(Connection from,Snapshot value) {
        if (snapshot().serverSupports() && peer==from) latest=value;
    }
    public static void request() {
        if (snapshot().serverSupports() && Util.getMillis()>=next) {
            next=Util.getMillis()+900;
            SourceNet.ask(0);
        }
    }
    public static void setEnabled(Source s,boolean on) {
        if (s!=null && snapshot().canManage()) SourceNet.ask(2+s.ordinal()*2+(on?1:0));
    }
    public static void recheck() {
        if (snapshot().canManage()) SourceNet.ask(1);
    }
}
