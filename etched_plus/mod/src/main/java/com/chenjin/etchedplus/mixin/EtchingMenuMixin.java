package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.*;
import net.minecraft.server.level.*;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.injection.callback.*;
import java.util.function.Supplier;
import com.google.common.cache.Cache;
import gg.moonflower.etched.api.record.TrackData;
import gg.moonflower.etched.api.sound.download.SoundSourceManager;
import java.io.IOException;
import gg.moonflower.etched.common.menu.EtchingMenu;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import java.util.concurrent.*;
import java.util.concurrent.CancellationException;

@Mixin(value=EtchingMenu.class, remap=false)
abstract class EtchingMenuMixin extends AbstractContainerMenu implements EtchSession.Access {
    protected EtchingMenuMixin(MenuType<?> type,int id) { super(type,id); }

    // Etched's synthetic lambdas, matched by name pattern plus exact descriptor instead of javac's
    // numbering (lambda$setupResultSlot$6/$7/$2 in Etched 3.0.4). MixinPrecheck checks each matches once.
    @Unique private static final String PRODUCE="/^lambda\\$setupResultSlot\\$\\d+$/ desc=/^\\(Lnet\\/minecraft\\/world\\/item\\/ItemStack;Lnet\\/minecraft\\/world\\/item\\/ItemStack;Lnet\\/minecraft\\/world\\/level\\/Level;\\)Lnet\\/minecraft\\/world\\/item\\/ItemStack;$/";
    @Unique private static final String READY="/^lambda\\$setupResultSlot\\$\\d+$/ desc=/^\\(ILnet\\/minecraft\\/world\\/item\\/ItemStack;\\)V$/";
    @Unique private static final String LOADER="/^lambda\\$setupResultSlot\\$\\d+$/ desc=/^\\(\\)Ljava\\/util\\/concurrent\\/CompletableFuture;$/";

    // The original supplier captured live stacks. They may have changed or been
    // returned by clearContainer before its server-side replay.
    @ModifyVariable(method=PRODUCE,at=@At("HEAD"),argsOnly=true,ordinal=0)
    private ItemStack etchedPlus$disc(ItemStack stack) {
        return etchedPlus$active==null ? stack : etchedPlus$active.input(0,stack);
    }
    @ModifyVariable(method=PRODUCE,at=@At("HEAD"),argsOnly=true,ordinal=1)
    private ItemStack etchedPlus$label(ItemStack stack) {
        return etchedPlus$active==null ? stack : etchedPlus$active.input(1,stack);
    }
    @Inject(method="m_6877_",at=@At("HEAD"))
    private void etchedPlus$removed(Player who,CallbackInfo ci) {
        if (etchedPlus$active!=null && who==player && EtchCompat.etching(player))
            access.execute((level,pos)->{
                if (level instanceof ServerLevel server) etchedPlus$active.close(server,pos,url);
            });
    }
    @Inject(method=READY,at=@At("HEAD"),cancellable=true)
    private void etchedPlus$closed(int id,ItemStack result,CallbackInfo ci) {
        if (etchedPlus$active!=null && etchedPlus$active.closed()) ci.cancel();
    }

    @Inject(method=PRODUCE,at=@At("RETURN"))
    private void etchedPlus$vinyl(ItemStack disc,ItemStack label,net.minecraft.world.level.Level level,
                                  CallbackInfoReturnable<ItemStack> result) {
        VinylData.etch(disc,result.getReturnValue());
    }

    @Shadow @Final private ContainerLevelAccess access;
    @Shadow private void setupResultSlot() { throw new AssertionError(); }
    @Shadow private CompletableFuture<?> currentRequest;
    @Shadow @Final private static Cache<String,CompletableFuture<TrackData[]>> DATA_CACHE;
    @Shadow private static void checkStatus(String input) throws IOException { throw new AssertionError(); }
    @Unique private EtchSession etchedPlus$active;
    @Unique private CompletableFuture<TrackData[]> etchedPlus$resolved;
    @Unique private IOException etchedPlus$statusError;
    @Unique private String etchedPlus$input;

    public EtchSession etchedPlus$session() { return etchedPlus$active; }
    public boolean etchedPlus$etching() { return EtchCompat.etching(player); }
    public java.util.Optional<net.minecraft.core.BlockPos> etchedPlus$pos() { return access.evaluate((level,pos)->pos); }
    public void etchedPlus$submit(ServerPlayer sender,long token) {
        if (etchedPlus$active!=null) access.execute((level,pos)->{
            if (level==sender.level()) etchedPlus$active.submit(sender,token,url,pos);
        });
    }
    // Every addSlot in the constructor; only the slot on Etched's result container is wrapped (no ordinal).
    @ModifyArg(method="<init>(ILnet/minecraft/world/entity/player/Inventory;Lnet/minecraft/world/inventory/ContainerLevelAccess;)V",at=@At(value="INVOKE",
        target="Lgg/moonflower/etched/common/menu/EtchingMenu;m_38897_(Lnet/minecraft/world/inventory/Slot;)Lnet/minecraft/world/inventory/Slot;"),index=0)
    private Slot etchedPlus$lock(Slot slot) {
        if (result==null || slot.container!=result) return slot;
        if (result instanceof EtchCompat.Owned owned) owned.etchedPlus$owner(player);
        return EtchSession.preview(this,slot,player);
    }
    @Shadow @Final private net.minecraft.world.Container result;

    @Override public void clicked(int index,int button,ClickType action,Player who) {
        if (index!=2 || !EtchCompat.etching(player)) super.clicked(index,button,action,who);
    }
    @Inject(method="m_7648_",at=@At("HEAD"),cancellable=true)
    private void etchedPlus$quick(Player who,int index,CallbackInfoReturnable<ItemStack> ci) {
        if (index==2 && EtchCompat.etching(player)) ci.setReturnValue(ItemStack.EMPTY);
    }

    @Inject(method="setupResultSlot",at=@At("HEAD"))
    private void etchedPlus$reset(CallbackInfo ci) {
        if (!(player instanceof ServerPlayer) || !EtchCompat.etching(player)) return;
        // Leave Etched's in-flight guard intact, even while an input slot is empty.
        if (etchedPlus$active!=null && !etchedPlus$active.lookup.onSetup(url)) etchedPlus$active=null;
    }

    // Resolve network data on Etched's executor. Replay it into Etched's original
    // supplier on the server so even labelIndex, input stacks and error packets stay there.
    @Redirect(method="setupResultSlot",at=@At(value="INVOKE",
        target="Ljava/util/concurrent/CompletableFuture;supplyAsync(Ljava/util/function/Supplier;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<ItemStack> etchedPlus$start(Supplier<ItemStack> task,Executor executor) {
        if (!EtchCompat.etching(player)) return CompletableFuture.supplyAsync(task,executor);
        var p=(ServerPlayer)player;
        String input=url;
        var session=new EtchSession(p,(EtchingMenu)(Object)this,input);
        var previous=etchedPlus$active;
        etchedPlus$active=session;
        if (previous!=null && previous.lookup.done()) {
            session.inherit(previous);
            var tracks=previous.lookup.data();
            session.lookup.finish(tracks);
            return CompletableFuture.completedFuture(tracks).thenApply(data->
                    etchedPlus$produce(task,input,session,data,null,false));
        }
        session.resolving();
        var request=OnlineSource.begin(p,session);
        boolean source=SoundSourceManager.isValidUrl(input);
        boolean local=TrackData.isLocalSound(input);
        return OnlineSource.lookup(p.getUUID(),input,request,()->{
            if (!request.current()) throw new CancellationException();
            try {
                if (source) {
                    var online=OnlineSource.menu(input,request);
                    if (online!=null) return DiscMusic.prepare(online.join());
                    if (PlusSource.matches(input))
                        return DiscMusic.prepare(new PlusSource().resolveTracks(input,null,java.net.Proxy.NO_PROXY).toArray(TrackData[]::new));
                    return DATA_CACHE.get(input,()->OnlineSource.nativeTracks(input))
                            .copy().orTimeout(20,TimeUnit.SECONDS).join();
                }
                if (!local) {
                    OnlineSource.checkDirect(input);
                    DiscMusic.probe(input,request::current);
                }
                return (TrackData[])null;
            } catch (IOException | ExecutionException ex) { throw new CompletionException(ex); }
        }).handleAsync((tracks,error)->{
            if (session.waiting()) {
                if (error!=null) session.failure(error);
                else try {
                    etchedPlus$produce(task,input,session,tracks,null,source);
                    session.backgroundResult();
                } catch (RuntimeException ex) { session.failure(ex); }
                throw new CancellationException(); // never enter Etched's result consumer
            }
            if (session.closed() || !request.current() || p.hasDisconnected() || p.containerMenu!=this || !input.equals(url))
                throw new CancellationException();
            if (error==null) {
                session.lookup.finish(tracks);
                if (session.lookup.refreshResult() || !session.matches(input)) {
                    // Etched captured the old stacks. Re-enter its material checks and
                    // capture fresh stacks, replaying only the completed lookup.
                    currentRequest=null;
                    setupResultSlot();
                    if (session.current()) session.waitingForMaterials();
                    throw new CancellationException(); // discard only the stale supplier
                }
            }
            if (error!=null && PlusSource.matches(input)) session.failure(error);
            if (error!=null && !session.matches(input)) {
                session.failure(error);
                throw new CompletionException(error);
            }
            return etchedPlus$produce(task,input,session,tracks,error,source);
        },p.server);
    }

    @Unique private ItemStack etchedPlus$produce(Supplier<ItemStack> task,String input,EtchSession session,
                                                  TrackData[] tracks,Throwable error,boolean source) {
        try {
            etchedPlus$input=input;
            session.observe(tracks);
            etchedPlus$resolved=error==null ? CompletableFuture.completedFuture(tracks==null ? null : java.util.Arrays.copyOf(tracks,tracks.length))
                    : CompletableFuture.failedFuture(error);
            if (error!=null && !source)
                etchedPlus$statusError=error.getCause() instanceof IOException io ? io : new IOException(error);
            var result=task.get();
            session.produced(result);
            return result;
        } catch (RuntimeException ex) {
            session.failure(ex);
            throw ex;
        } finally {
            etchedPlus$input=null;
            etchedPlus$resolved=null;
            etchedPlus$statusError=null;
        }
    }
    @Inject(method="setupResultSlot",at=@At("RETURN"))
    private void etchedPlus$idle(CallbackInfo ci) {
        if (player instanceof ServerPlayer p && EtchCompat.etching(player) && etchedPlus$active==null)
            (etchedPlus$active=new EtchSession(p,(EtchingMenu)(Object)this,url)).idle();
    }

    // Pin the URL only during server replay. Native async work reads Etched's live URL.
    @Redirect(method={PRODUCE,LOADER},at=@At(value="FIELD",
        target="Lgg/moonflower/etched/common/menu/EtchingMenu;url:Ljava/lang/String;",opcode=180))
    private String etchedPlus$url(EtchingMenu menu) {
        return etchedPlus$input==null ? url : etchedPlus$input;
    }
    @Inject(method=READY,at=@At("RETURN"))
    private void etchedPlus$ready(int id,ItemStack result,CallbackInfo ci) {
        if (EtchCompat.etching(player) && etchedPlus$active!=null) etchedPlus$active.complete(url,result);
    }
    @Shadow @Final private Player player;

    @Shadow private String url;

    @Inject(method="setUrl", at=@At(value="INVOKE",
            target="Lgg/moonflower/etched/common/menu/EtchingMenu;setupResultSlot()V"))
    private void etchedPlus$change(String next, org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        OnlineSource.cancel(player);
        if (!EtchCompat.etching(player)) return;
        etchedPlus$active=null;
    }

    // Supply the completed lookup without doing a second cache or network request.
    @Redirect(method=PRODUCE, at=@At(value="INVOKE",
            target="Lcom/google/common/cache/Cache;get(Ljava/lang/Object;Ljava/util/concurrent/Callable;)Ljava/lang/Object;"))
    private Object etchedPlus$tracks(Cache<Object,Object> cache, Object key, Callable<Object> loader) throws ExecutionException {
        if (etchedPlus$resolved==null) {
            if (key instanceof String input && OnlineSource.isManagedUrl(input))
                return OnlineSource.resolveManagedDirect(player,input);
            return cache.get(key,loader);
        }
        return etchedPlus$resolved;
    }
    // Another mod's hook on TrackData.save must not download on the server thread during replay.
    @Redirect(method=PRODUCE,at=@At(value="INVOKE",
            target="Lgg/moonflower/etched/common/item/EtchedMusicDiscItem;setMusic(Lnet/minecraft/world/item/ItemStack;[Lgg/moonflower/etched/api/record/TrackData;)V"))
    private void etchedPlus$music(ItemStack disc,TrackData[] tracks) {
        DiscMusic.write(disc,tracks,etchedPlus$input!=null);
    }
    @Redirect(method=PRODUCE,at=@At(value="INVOKE",
            target="Lgg/moonflower/etched/common/menu/EtchingMenu;checkStatus(Ljava/lang/String;)V"))
    private void etchedPlus$status(String input) throws IOException {
        if (etchedPlus$resolved==null) checkStatus(input);
        else if (etchedPlus$statusError!=null) throw etchedPlus$statusError;
    }
}
