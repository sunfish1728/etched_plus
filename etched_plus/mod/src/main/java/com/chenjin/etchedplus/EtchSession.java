package com.chenjin.etchedplus;

import com.chenjin.etchedplus.EtchRules.*;
import gg.moonflower.etched.api.record.*;
import gg.moonflower.etched.common.menu.EtchingMenu;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.concurrent.ThreadLocalRandom;
import java.util.Optional;

public final class EtchSession {
    public interface Access {
        void etchedPlus$submit(ServerPlayer player,long token);
        EtchSession etchedPlus$session();
        Optional<net.minecraft.core.BlockPos> etchedPlus$pos();
    }

    // Wrap only the third addSlot argument. Preserve Etched's onTake when disabled.
    public static Slot preview(net.minecraft.world.inventory.AbstractContainerMenu menu,Slot original) {
        boolean etching=menu instanceof EtchingMenu;
        return new Slot(original.container,original.getContainerSlot(),original.x,original.y) {
            // Container rendering and slot hit testing use isActive. Keep getItem intact.
            @Override public boolean isActive() {
                return !EtchLayout.hidden(Config.ETCH.get(),etching,index) && original.isActive();
            }
            public boolean mayPlace(ItemStack item) { return false; }
            public boolean mayPickup(Player p) { return !Config.ETCH.get() && original.mayPickup(p); }
            @Override public ItemStack remove(int amount) {
                return Config.ETCH.get() ? ItemStack.EMPTY : super.remove(amount);
            }
            @Override public Optional<ItemStack> tryRemove(int amount,int max,Player p) {
                return Config.ETCH.get() ? Optional.empty() : super.tryRemove(amount,max,p);
            }
            @Override public ItemStack safeTake(int amount,int max,Player p) {
                return Config.ETCH.get() ? ItemStack.EMPTY : super.safeTake(amount,max,p);
            }
            public void onTake(Player p,ItemStack stack) { original.onTake(p,stack); }
        };
    }

    private final long token = ThreadLocalRandom.current().nextLong();
    private final ServerPlayer player;
    private final EtchingMenu menu;
    private final String url;
    private final ItemStack disc,label;
    private final int pattern;
    private Stage stage = Stage.IDLE;
    public final Lookup<TrackData[]> lookup;
    private ItemStack produced = ItemStack.EMPTY;
    private String track = "";
    private String resolvedTrack;
    // EtchedMusicDiscItem.setMusic splits the album header into Album and writes
    // resolved[1..] to Music. getStackMusic returns only that playable slice.
    static <T> T expected(T[] tracks,boolean storedMusic) {
        if (tracks==null || tracks.length==0) return null;
        return tracks[!storedMusic && tracks.length>1 ? 1 : 0];
    }
    public void observe(TrackData[] tracks) {
        var selected=expected(tracks,false);
        if (selected!=null) resolvedTrack=selected.url();
    }
    private static TrackData selected(ItemStack stack) {
        return expected(PlayableRecord.getStackMusic(stack).orElse(null),true);
    }

    public EtchSession(ServerPlayer player,EtchingMenu menu,String url) {
        this.player=player;
        this.menu=menu;
        this.url=url==null ? "" : url;
        lookup=new Lookup<>(this.url);
        disc=item(0).copy();
        label=item(1).copy();
        pattern=menu.getLabelIndex();
    }

    private ItemStack item(int i) { return menu.getSlot(i).getItem(); }
    public boolean current() {
        return player.containerMenu==menu && ((Access)menu).etchedPlus$session()==this;
    }
    public boolean matches(String input) {
        return url.equals(input==null ? "" : input) && pattern==menu.getLabelIndex()
                && ItemStack.matches(disc,item(0)) && ItemStack.matches(label,item(1));
    }
    public void idle() {
        if (!url.isBlank() && !TrackData.isValidURL(url)) failed();
        else send(Stage.IDLE,0,Component.empty(),null);
    }
    private void failed() {
        if (stage!=Stage.FAILED) send(Stage.FAILED,0,Component.translatable("etched_plus.etch.invalid"),null);
    }
    private void send(Stage next,int value,Component reason,TrackData data) {
        if (!current()) return;
        stage=next;
        var link=OnlineLink.parse(url);
        var source=link!=null ? (link.youtube()?Source.YOUTUBE:Source.BILIBILI)
                : url.startsWith(PlusSource.PREFIX)?Source.UPLOAD:Source.ETCHED_NATIVE;
        var store=EtchedPlus.store;
        int seconds=data==null || store==null ? -1 : store.duration(data.url());
        EtchNet.send(player,new EtchNet.Status(menu.containerId,token,url,stage,value,reason,
                data==null?"":clip(data.title().getString()),data==null?"":clip(data.artist()),seconds,source));
    }
    private static String clip(String s) { return s.substring(0,Math.min(256,s.length())); }
    public void progress(Stage next,int value,Component reason) {
        if (!EtchRules.progressAllowed(stage,next)) return;
        if (next==Stage.DOWNLOADING && !lookup.advance(value)) return;
        send(next,value,reason,null);
    }
    public void waitingForMaterials() {
        send(Stage.IDLE,0,Component.empty(),null);
    }
    public void resolving() { send(Stage.RESOLVING,0,Component.empty(),null); }
    public void produced(ItemStack result) { produced=result.copy(); }
    public void failure(Throwable cause) {
        while (cause instanceof java.util.concurrent.CompletionException && cause.getCause()!=null)
            cause=cause.getCause();
        String reason=cause instanceof java.net.UnknownHostException?"host":
                cause instanceof java.net.SocketTimeoutException?"timeout":"invalid";
        if (stage!=Stage.FAILED) send(Stage.FAILED,0,Component.translatable("etched_plus.etch."+reason),null);
    }
    public void complete(String input,ItemStack result) {
        if (!current() || !matches(input) || !ItemStack.matches(produced,result)) return;
        var data=selected(result);
        if (data==null || data.url().isBlank() || !ItemStack.matches(item(2),produced)) { failed(); return; }
        track=TrackData.isLocalSound(url) ? new net.minecraft.resources.ResourceLocation(url).toString()
                : resolvedTrack==null ? url : resolvedTrack;
        if (!track.equals(data.url()) || track.length()>32767) { failed(); return; }
        send(Stage.READY,100,Component.empty(),data);
    }
    public void submit(ServerPlayer sender,long id,String input,net.minecraft.core.BlockPos pos) {
        if (sender!=player || token!=id || !current() || !Config.ETCH.get() || sender.isSpectator()
                || !sender.isAlive() || !menu.stillValid(player) || !matches(input)) return;
        var level=sender.serverLevel();
        var jobs=EtchJobs.get(level);
        if (jobs.busy(pos)) {
            sender.displayClientMessage(Component.translatable("etched_plus.etch.busy"),true);
            return;
        }
        var data=selected(item(2));
        if (!EtchRules.valid(stage,jobs.busy(pos),!disc.isEmpty() && !label.isEmpty(),
                !item(2).isEmpty() && ItemStack.matches(item(2),produced),url,input,
                data==null?"":data.url(),track)) return;
        jobs.start(level,pos,player,menu,produced.copy(),track);
    }
}
