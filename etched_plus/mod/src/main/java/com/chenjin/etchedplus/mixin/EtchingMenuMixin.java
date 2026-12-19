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

    @Shadow @Final private ContainerLevelAccess access;
    @Shadow private int urlId;
    @Shadow private int currentRequestId;
    @Shadow private CompletableFuture<?> currentRequest;
    @Shadow @Final private static Cache<String,CompletableFuture<TrackData[]>> DATA_CACHE;
    @Shadow private static void checkStatus(String input) throws IOException { throw new AssertionError(); }
    @Unique private EtchSession etchedPlus$active;
    @Unique private CompletableFuture<TrackData[]> etchedPlus$resolved;
    @Unique private IOException etchedPlus$statusError;
    @Unique private String etchedPlus$input;

    public EtchSession etchedPlus$session() { return etchedPlus$active; }
    public void etchedPlus$submit(ServerPlayer sender,long token) {
        if (etchedPlus$active!=null) access.execute((level,pos)->{
            if (level==sender.level()) etchedPlus$active.submit(sender,token,url,pos);
        });
    }
    @ModifyArg(method="<init>(ILnet/minecraft/world/entity/player/Inventory;Lnet/minecraft/world/inventory/ContainerLevelAccess;)V",at=@At(value="INVOKE",ordinal=2,
        target="Lgg/moonflower/etched/common/menu/EtchingMenu;m_38897_(Lnet/minecraft/world/inventory/Slot;)Lnet/minecraft/world/inventory/Slot;"),index=0)
    private Slot etchedPlus$lock(Slot slot) { return EtchSession.preview(slot); }

    @Override public void clicked(int index,int button,ClickType action,Player who) {
        if (index!=2 || !Config.ETCH.get()) super.clicked(index,button,action,who);
    }
    @Inject(method="m_7648_",at=@At("HEAD"),cancellable=true)
    private void etchedPlus$quick(Player who,int index,CallbackInfoReturnable<ItemStack> ci) {
        if (index==2 && Config.ETCH.get()) ci.setReturnValue(ItemStack.EMPTY);
    }

    @Inject(method="setupResultSlot",at=@At("HEAD"))
    private void etchedPlus$reset(CallbackInfo ci) {
        if (!(player instanceof ServerPlayer) || !Config.ETCH.get()) return;
        if (currentRequest!=null && !currentRequest.isDone() && currentRequestId==urlId) {
            if (etchedPlus$active!=null && etchedPlus$active.matches(url)) return;
            ++urlId; // also invalidate in-flight requests on material or pattern changes
            OnlineSource.cancel(player);
        }
        etchedPlus$active=null;
    }

    // Resolve network data on Etched's executor. Replay it into Etched's original
    // supplier on the server so even labelIndex, input stacks and error packets stay there.
    @Redirect(method="setupResultSlot",at=@At(value="INVOKE",
        target="Ljava/util/concurrent/CompletableFuture;supplyAsync(Ljava/util/function/Supplier;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<ItemStack> etchedPlus$start(Supplier<ItemStack> task,Executor executor) {
        var p=(ServerPlayer)player;
        String input=url;
        var session=Config.ETCH.get() ? new EtchSession(p,(EtchingMenu)(Object)this,input) : null;
        etchedPlus$active=session;
        if (session!=null) session.resolving();
        var request=OnlineSource.begin(p,session);
        boolean source=SoundSourceManager.isValidUrl(input);
        boolean local=TrackData.isLocalSound(input);
        return CompletableFuture.supplyAsync(()->{
            if (!request.current()) throw new CancellationException();
            try {
                if (source) {
                    var online=OnlineSource.menu(input,request);
                    return (online!=null ? online : DATA_CACHE.get(input,()->
                            SoundSourceManager.resolveTracks(input,null,java.net.Proxy.NO_PROXY))).join();
                }
                if (!local) checkStatus(input);
                return (TrackData[])null;
            } catch (IOException | ExecutionException ex) { throw new CompletionException(ex); }
        },executor).handleAsync((tracks,error)->{
            if (!request.current() || p.hasDisconnected() || p.containerMenu!=this || !input.equals(url))
                throw new CancellationException();
            try {
                etchedPlus$input=input;
                if (session!=null) session.observe(tracks);
                etchedPlus$resolved=error==null ? CompletableFuture.completedFuture(tracks==null ? null : tracks.clone())
                        : CompletableFuture.failedFuture(error);
                if (error!=null && !source)
                    etchedPlus$statusError=error.getCause() instanceof IOException io ? io : new IOException(error);
                var result=task.get();
                if (session!=null) session.produced(result);
                return result;
            } catch (RuntimeException ex) {
                if (session!=null) session.failure(ex);
                throw ex;
            } finally {
                etchedPlus$input=null;
                etchedPlus$resolved=null;
                etchedPlus$statusError=null;
            }
        },p.server);
    }
    @Inject(method="setupResultSlot",at=@At("RETURN"))
    private void etchedPlus$idle(CallbackInfo ci) {
        if (player instanceof ServerPlayer p && Config.ETCH.get() && etchedPlus$active==null)
            (etchedPlus$active=new EtchSession(p,(EtchingMenu)(Object)this,url)).idle();
    }

    // Both the URL check and the original result supplier now run on the server.
    @Redirect(method={"lambda$setupResultSlot$6","lambda$setupResultSlot$2"},at=@At(value="FIELD",
        target="Lgg/moonflower/etched/common/menu/EtchingMenu;url:Ljava/lang/String;",opcode=180))
    private String etchedPlus$url(EtchingMenu menu) {
        return etchedPlus$input;
    }
    @Inject(method="lambda$setupResultSlot$7",at=@At("RETURN"))
    private void etchedPlus$ready(int id,ItemStack result,CallbackInfo ci) {
        if (etchedPlus$active!=null) etchedPlus$active.complete(url,result);
    }
    @Shadow @Final private Player player;

    @Shadow private String url;

    @Inject(method="setUrl", at=@At(value="INVOKE",
            target="Lgg/moonflower/etched/common/menu/EtchingMenu;setupResultSlot()V"))
    private void etchedPlus$change(String next, org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        OnlineSource.cancel(player);
    }

    // Supply the completed lookup without doing a second cache or network request.
    @Redirect(method="lambda$setupResultSlot$6", at=@At(value="INVOKE",
            target="Lcom/google/common/cache/Cache;get(Ljava/lang/Object;Ljava/util/concurrent/Callable;)Ljava/lang/Object;"))
    private Object etchedPlus$tracks(Cache<Object,Object> cache, Object key, Callable<Object> loader) {
        return etchedPlus$resolved;
    }
    @Redirect(method="lambda$setupResultSlot$6",at=@At(value="INVOKE",
            target="Lgg/moonflower/etched/common/menu/EtchingMenu;checkStatus(Ljava/lang/String;)V"))
    private void etchedPlus$status(String input) throws IOException {
        if (etchedPlus$statusError!=null) throw etchedPlus$statusError;
    }
}
