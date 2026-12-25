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
        /** Whether the Etched Plus flow runs for this menu's player. */
        boolean etchedPlus$etching();
    }

    // Wrap Etched's result slot (the one on its result container). Preserve the original slot when disabled.
    // owner is the menu's player: the flow can be off for one player whose client cannot show it.
    public static Slot preview(net.minecraft.world.inventory.AbstractContainerMenu menu,Slot original,Player owner) {
        if (!EtchCompat.etching(owner)) return original;
        boolean etching=menu instanceof EtchingMenu;
        return new Slot(original.container,original.getContainerSlot(),original.x,original.y) {
            // Container rendering and slot hit testing use isActive. Keep getItem intact.
            @Override public boolean isActive() {
                return !EtchLayout.hidden(EtchCompat.etching(owner),etching,index) && original.isActive();
            }
            @Override public boolean mayPlace(ItemStack item) {
                return !EtchCompat.etching(owner) && original.mayPlace(item);
            }
            @Override public boolean mayPickup(Player p) {
                return !EtchCompat.etching(owner) && original.mayPickup(p);
            }
            @Override public ItemStack remove(int amount) {
                return EtchCompat.etching(owner) ? ItemStack.EMPTY : original.remove(amount);
            }
            @Override public Optional<ItemStack> tryRemove(int amount,int max,Player p) {
                return EtchCompat.etching(owner) ? Optional.empty() : original.tryRemove(amount,max,p);
            }
            @Override public ItemStack safeTake(int amount,int max,Player p) {
                return EtchCompat.etching(owner) ? ItemStack.EMPTY : original.safeTake(amount,max,p);
            }
            @Override public boolean allowModification(Player p) {
                return !EtchCompat.etching(owner) && original.allowModification(p);
            }
            @Override public int getMaxStackSize() { return original.getMaxStackSize(); }
            @Override public int getMaxStackSize(ItemStack stack) { return original.getMaxStackSize(stack); }
            @Override public void set(ItemStack stack) { original.set(stack); }
            @Override public void setChanged() { original.setChanged(); }
            @Override public void onTake(Player p,ItemStack stack) { original.onTake(p,stack); }
        };
    }

    private final long token = ThreadLocalRandom.current().nextLong();
    private final ServerPlayer player;
    private final EtchingMenu menu;
    private final String url;
    private final ItemStack disc,label;
    private final int pattern;
    OnlineSource.Request request;
    private long readyAt;
    private int progress;
    private Component reason;
    private boolean closed,waiting;
    private ItemStack heldDisc,heldLabel;

    public void inherit(EtchSession previous) { request=previous.request; }
    public boolean waiting() { return waiting; }
    public boolean closed() { return closed; }
    public ItemStack input(int index,ItemStack original) {
        return waiting ? (index==0 ? heldDisc : heldLabel) : original;
    }
    public void close(net.minecraft.server.level.ServerLevel level,net.minecraft.core.BlockPos pos,String input) {
        if (closed || request==null || !current() || !url.equals(input)) return;
        closed=true;
        if (player.hasDisconnected() || player.isSpectator() || !player.server.isRunning()
                || !Config.bool(Config.CONTINUE)) return;
        var d=item(0);
        var l=item(1);
        boolean inputs=!d.isEmpty() && !l.isEmpty();
        if (!EtchRules.keep(stage,System.nanoTime()-readyAt,inputs)) {
            if (!inputs) OnlineSource.storeOnly(request);
            return;
        }
        if (stage==Stage.READY && (!matches(input) || !ItemStack.matches(item(2),produced))) return;
        heldDisc=d.copyWithCount(1);
        heldLabel=l.copyWithCount(1);
        if (!EtchJobs.get(level).keep(level,pos.immutable(),player,this,d,l)) return;
        waiting=true;
        player.sendSystemMessage(Component.translatable("etched_plus.etch.continue"));
        if (stage!=Stage.READY && lookup.done()) {
            try { backgroundResult(); }
            catch (RuntimeException ex) { failure(ex); }
        }
    }
    public void backgroundResult() {
        if (!waiting || state()==Stage.FAILED) return;
        var data=selected(produced);
        if (data==null || !validate(data) || ItemStack.matches(heldDisc,produced)) failed();
        else stage=Stage.READY;
    }
    Stage state() {
        if (stage!=Stage.FAILED && stage!=Stage.READY && request.timedOut())
            send(Stage.FAILED,0,Component.translatable("etched_plus.etch.timeout"),null);
        return stage;
    }
    Component status() {
        var text=Component.translatable("etched_plus.etch."+stage.name().toLowerCase(java.util.Locale.ROOT),progress);
        if (stage!=Stage.DOWNLOADING) text.append(" "+switch(stage) {
            case READY -> 100;
            case QUEUED -> 0;
            default -> progress;
        }+"%");
        return text;
    }
    Component error() {
        return OnlineLink.parse(url)==null ? reason : OnlineSource.manualHint(reason);
    }
    void release() {
        waiting=false;
        OnlineSource.cancelRequest(request);
    }
    ItemStack output() { return produced; }
    String track() { return track; }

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
        return !closed && EtchCompat.supported("EtchingMenuMixin") && player.containerMenu==menu && (Object)menu instanceof Access access && access.etchedPlus$session()==this;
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
        if (waiting) {
            stage=next;
            progress=value;
            this.reason=reason;
            return;
        }
        if (!current()) return;
        if (next==Stage.READY && stage!=Stage.READY) readyAt=System.nanoTime();
        stage=next;
        progress=value;
        var link=OnlineLink.parse(url);
        var source=link!=null ? (link.youtube()?Source.YOUTUBE:Source.BILIBILI)
                : url.startsWith(PlusSource.PREFIX)?Source.UPLOAD:Source.ETCHED_NATIVE;
        var store=EtchedPlus.store;
        int seconds=data==null || store==null ? -1 : store.duration(data.url());
        EtchNet.send(player,new EtchNet.Status(menu.containerId,token,url,stage,value,reason,
                data==null?"":clip(data.title().getString()),data==null?"":clip(data.artist()),seconds,source));
    }
    private static String clip(String s) { return s.substring(0,Math.min(256,s.length())); }
    void retry(Component reason) {
        if (stage!=Stage.DOWNLOADING && stage!=Stage.RESOLVING) return;
        lookup.retry();
        send(Stage.RESOLVING,0,reason,null);
    }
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
        String reason=PlusSource.matches(url)?"retry":cause instanceof java.net.UnknownHostException?"host":
                cause instanceof java.net.SocketTimeoutException?"timeout":"invalid";
        if (stage!=Stage.FAILED) send(Stage.FAILED,0,Component.translatable("etched_plus.etch."+reason),null);
    }
    public void complete(String input,ItemStack result) {
        if (!current() || !matches(input) || !ItemStack.matches(produced,result)) return;
        var data=selected(result);
        if (data==null || data.url().isBlank() || !ItemStack.matches(item(2),produced)) { failed(); return; }
        if (!validate(data)) { failed(); return; }
        send(Stage.READY,100,Component.empty(),data);
    }
    private boolean validate(TrackData data) {
        track=TrackData.isLocalSound(url) ? new net.minecraft.resources.ResourceLocation(url).toString()
                : resolvedTrack==null ? url : resolvedTrack;
        return !track.isBlank() && track.equals(data.url()) && track.length()<=32767;
    }
    public void submit(ServerPlayer sender,long id,String input,net.minecraft.core.BlockPos pos) {
        if (sender!=player || !current() || !EtchCompat.etching(sender) || sender.isSpectator()
                || !sender.isAlive() || !menu.stillValid(player)) return;
        if (token!=id || !matches(input)) {
            send(stage,stage==Stage.READY?100:0,Component.empty(),stage==Stage.READY?selected(item(2)):null);
            return;
        }
        var level=sender.serverLevel();
        var jobs=EtchJobs.get(level);
        if (jobs.busy(pos)) {
            sender.displayClientMessage(Component.translatable("etched_plus.etch.busy"),true);
            send(stage,stage==Stage.READY?100:0,Component.translatable("etched_plus.etch.busy"),
                    stage==Stage.READY?selected(item(2)):null);
            return;
        }
        var data=selected(item(2));
        if (!EtchRules.valid(stage,jobs.busy(pos),!disc.isEmpty() && !label.isEmpty(),
                !item(2).isEmpty() && ItemStack.matches(item(2),produced),url,input,
                data==null?"":data.url(),track)) {
            send(stage,stage==Stage.READY?100:0,Component.empty(),stage==Stage.READY?data:null);
            return;
        }
        jobs.start(level,pos,player,menu,produced.copy(),track);
        if (current()) {
            // start() refused without closing the menu (job cap or checkpoint failure); let the client retry.
            send(stage,stage==Stage.READY?100:0,Component.empty(),stage==Stage.READY?data:null);
        }
    }
}
