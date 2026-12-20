package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.ToolNet;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraftforge.fml.loading.FMLPaths;

public final class ToolStatus {
    public enum State { UNKNOWN, READY, DOWNLOADING, CHECKING, FAILED, MISSING, DISABLED }
    public record Part(State state,String version,int percent,String detail) {}
    public record Snapshot(Part ytdlp,Part runtime,String runtimeName,boolean canManage,boolean serverSupports,long receivedAt) {}
    public enum Action { CHECK_UPDATE, REDOWNLOAD_YTDLP, REDOWNLOAD_RUNTIME }
    private static final Part UNKNOWN=new Part(State.UNKNOWN,"",-1,"");
    private static Connection peer;
    private static Snapshot latest;
    private static boolean failure;
    private static long next;
    private ToolStatus() {}

    public static Snapshot snapshot() {
        var listener=Minecraft.getInstance().getConnection();
        Connection connection=listener==null ? null : listener.getConnection();
        if (latest==null || peer!=connection) {
            peer=connection;
            latest=new Snapshot(UNKNOWN,UNKNOWN,"",false,peer!=null && ToolNet.present(peer),0);
            failure=false;
            next=0;
        }
        return latest;
    }
    public static void receive(Connection from,Snapshot value,boolean failed) {
        if (!snapshot().serverSupports() || from!=peer) return;
        if (value!=null) latest=value;
        else failure=failed;
    }
    public static void request() {
        if (!snapshot().serverSupports() || Util.getMillis()<next) return;
        next=Util.getMillis()+900;
        ToolNet.ask(null);
    }
    public static void action(Action a) {
        if (a!=null && snapshot().canManage()) ToolNet.ask(a);
    }
    public static boolean lastFailureWasOnline() { snapshot(); return failure; }
    public static boolean openFolderAvailable() { return Minecraft.getInstance().hasSingleplayerServer(); }
    public static void openBinFolder() {
        if (openFolderAvailable()) Util.getPlatform().openFile(FMLPaths.GAMEDIR.get().resolve("etched_plus/bin").toFile());
    }
}
