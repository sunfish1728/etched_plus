package com.chenjin.etchedplus;

import gg.moonflower.etched.common.item.EtchedMusicDiscItem;
import gg.moonflower.etched.common.menu.EtchingMenu;
import gg.moonflower.etched.core.registry.EtchedBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.player.*;
import net.minecraftforge.event.level.ChunkWatchEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import java.util.*;
import java.nio.file.*;

@Mod.EventBusSubscriber(modid="etched_plus")
public final class EtchJobs extends SavedData {
    private static final String RELEASE="etched_plus_release";
    private static final String OWNER="etched_plus_owner";
    private final Map<BlockPos,JobData> jobs=new HashMap<>();
    // A delivery keeps its chosen outcome across retries, even if the table changes.
    private static final class Delivery {
        final UUID id;
        int stage; // 0 working, 1 result, 2 refund disc, 3 refund label
        Delivery(UUID id,int stage) { this.id=id; this.stage=stage; }
    }
    private final Map<BlockPos,Delivery> deliveries=new HashMap<>();
    // Records that could not be read, kept verbatim so they survive saves and can be recovered by hand.
    private final ListTag quarantine=new ListTag();
    // Transient scheduling: jobs indexed by chunk, next due tick per job, and tables known to have been broken.
    private final Map<Long,Set<BlockPos>> byChunk=new HashMap<>();
    private final Map<BlockPos,Long> due=new HashMap<>();
    private final Set<BlockPos> broken=new HashSet<>();
    private long nextScan;
    private static final int MAX_JOBS=512;
    private final Set<ItemEntity> restricted=Collections.newSetFromMap(new WeakHashMap<>());

    static EtchJobs get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(EtchJobs::read,EtchJobs::new,"etched_plus_jobs");
    }
    static EtchJobs read(CompoundTag tag) {
        var data=new EtchJobs();
        for (var entry:tag.getList("quarantine",Tag.TAG_COMPOUND)) data.quarantine.add(entry.copy());
        for (var entry:tag.getList("jobs",Tag.TAG_COMPOUND)) {
            var n=(CompoundTag)entry;
            try {
                var job=JobData.read(n);
                BlockPos pos=BlockPos.of(job.position()).immutable();
                if (data.jobs.containsKey(pos)) throw new IllegalArgumentException("duplicate etching job at "+pos);
                data.jobs.put(pos,job);
                data.index(pos);
                data.deliveries.put(pos,new Delivery(n.hasUUID("delivery") ? n.getUUID("delivery") : null,
                        Math.max(0,Math.min(3,n.getInt("stage")))));
            } catch (RuntimeException error) {
                com.mojang.logging.LogUtils.getLogger().error("Quarantined unreadable etching job",error);
                if (data.quarantine.size()<256) data.quarantine.add(n.copy());
            }
        }
        return data;
    }
    public CompoundTag save(CompoundTag tag) {
        var list=new ListTag();
        jobs.forEach((pos,j)->{
            var n=j.save();
            Delivery d=deliveries.get(pos);
            if (d!=null && d.id!=null) {
                n.putUUID("delivery",d.id);
                n.putInt("stage",d.stage);
            }
            list.add(n);
        });
        tag.put("jobs",list);
        if (!quarantine.isEmpty()) tag.put("quarantine",quarantine.copy());
        return tag;
    }
    // Waiting jobs are encoded as stage 2 refunds, including for 0.14.0.
    // Only this live map can promote one to an animation.
    private final Map<BlockPos,EtchSession> waiting=new HashMap<>();

    boolean keep(ServerLevel level,BlockPos pos,ServerPlayer player,EtchSession session,ItemStack disc,ItemStack label) {
        if (busy(pos) || jobs.size()>=MAX_JOBS) return false;
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        if (chunk!=null && !chunk.getBlockState(pos).is(EtchedBlocks.ETCHING_TABLE.get())) return false;
        var j=new JobData(pos.asLong(),player.getUUID(),player.getGameProfile().getName(),level.getGameTime(),
                1,0,0,0,"",new CompoundTag(),disc.copyWithCount(1).serializeNBT(),label.copyWithCount(1).serializeNBT());
        if (!OnlineSource.reserve(session.request)) return false;
        if (!saveWaiting(pos,j,()->checkpoint(level))) {
            session.release();
            player.sendSystemMessage(Component.translatable("etched_plus.etch.save_failed"));
            return false;
        }
        disc.shrink(1);
        label.shrink(1);
        waiting.put(pos,session);
        index(pos);
        nextScan=0;
        return true;
    }
    boolean saveWaiting(BlockPos pos,JobData job,java.util.function.BooleanSupplier checkpoint) {
        jobs.put(pos,job);
        deliveries.put(pos,new Delivery(UUID.randomUUID(),2));
        if (checkpoint.getAsBoolean()) return true;
        jobs.remove(pos);
        deliveries.remove(pos);
        return false;
    }
    boolean promote(BlockPos pos,JobData started,java.util.function.BooleanSupplier checkpoint) {
        var refund=jobs.put(pos,started);
        deliveries.get(pos).stage=0;
        if (checkpoint.getAsBoolean()) return true;
        jobs.put(pos,refund);
        deliveries.get(pos).stage=2;
        return false;
    }
    private void cancel(BlockPos pos) {
        var session=waiting.remove(pos);
        if (session!=null) {
            session.release();
            due.remove(pos);
            nextScan=0;
        }
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer player) {
            for (var level:player.server.getAllLevels()) {
                var data=get(level);
                for (var pos:List.copyOf(data.waiting.keySet()))
                    if (player.getUUID().equals(data.jobs.get(pos).owner())) data.cancel(pos);
            }
        }
    }
    private boolean animating(BlockPos pos) {
        return deliveries.get(pos).stage==0;
    }
    boolean busy(BlockPos pos) { return jobs.containsKey(pos); }
    private void index(BlockPos pos) {
        byChunk.computeIfAbsent(ChunkPos.asLong(pos),k->new HashSet<>()).add(pos);
    }
    private void unindex(BlockPos pos) {
        var set=byChunk.get(ChunkPos.asLong(pos));
        if (set!=null && set.remove(pos) && set.isEmpty()) byChunk.remove(ChunkPos.asLong(pos));
        due.remove(pos);
        broken.remove(pos);
    }
    private static EtchNet.Start packet(ServerLevel level,JobData j) {
        return new EtchNet.Start(level.dimension().location(),BlockPos.of(j.position()),j.start(),j.ticks(),
                j.primary(),j.secondary(),VinylData.animation(j.result().getCompound("tag"),j.discColor()),j.track(),j.name(),
                VinylData.body(j.result().getCompound("tag")).layers());
    }
    void start(ServerLevel level,BlockPos pos,ServerPlayer player,EtchingMenu menu,ItemStack result,String track) {
        if (busy(pos) || !level.getBlockState(pos).is(EtchedBlocks.ETCHING_TABLE.get())) return;
        if (jobs.size()>=MAX_JOBS) {
            player.displayClientMessage(Component.translatable("etched_plus.command.jobs_full"),true);
            return;
        }
        var disc=menu.getSlot(0).getItem();
        var label=menu.getSlot(1).getItem();
        var job=new JobData(pos.asLong(),player.getUUID(),player.getGameProfile().getName(),level.getGameTime(),
                (int)Math.round(Config.SECONDS.get()*20),EtchedMusicDiscItem.getLabelPrimaryColor(result),
                EtchedMusicDiscItem.getLabelSecondaryColor(result),EtchedMusicDiscItem.getDiscColor(result),track,
                result.serializeNBT(),disc.copyWithCount(1).serializeNBT(),label.copyWithCount(1).serializeNBT());
        deliveries.put(pos.immutable(),new Delivery(UUID.randomUUID(),0));
        jobs.put(pos.immutable(),job);
        index(pos.immutable());
        nextScan=0;
        setDirty();
        if (!checkpoint(level)) {
            jobs.remove(pos);
            unindex(pos);
            deliveries.remove(pos);
            player.displayClientMessage(Component.translatable("etched_plus.etch.save_failed"),true);
            return;
        }
        // No onTake or slotsChanged here. Closing returns any remaining input stacks.
        disc.shrink(1);
        label.shrink(1);
        menu.getSlot(2).set(ItemStack.EMPTY);
        player.closeContainer();
        EtchNet.tracking(level,pos,packet(level,job));
    }
    @SubscribeEvent public static void opened(PlayerContainerEvent.Open e) {
        if (e.getEntity() instanceof ServerPlayer p && e.getContainer() instanceof EtchingMenu menu && EtchCompat.etching(p))
            EtchNet.send(p,new EtchNet.Status(menu.containerId,0,"",EtchRules.Stage.IDLE,0,Component.empty(),
                    "","",-1,EtchRules.Source.ETCHED_NATIVE));
    }
    @SubscribeEvent public static void use(PlayerInteractEvent.RightClickBlock e) {
        if (e.getLevel() instanceof ServerLevel level && level.getBlockState(e.getPos()).is(EtchedBlocks.ETCHING_TABLE.get())
                && get(level).busy(e.getPos())) {
            var data=get(level);
            var pos=e.getPos();
            var session=data.waiting.get(pos);
            var player=e.getEntity();
            if (session!=null && e.getHand()==net.minecraft.world.InteractionHand.MAIN_HAND
                    && player.isShiftKeyDown() && player.getMainHandItem().isEmpty()
                    && player.getUUID().equals(data.jobs.get(pos).owner())) {
                data.cancel(pos);
                player.displayClientMessage(Component.translatable("etched_plus.etch.cancelled"),true);
            } else player.displayClientMessage(session==null ? Component.translatable("etched_plus.etch.busy")
                    : session.status(),true);
            e.setCancellationResult(InteractionResult.CONSUME);
            e.setCanceled(true);
        }
    }
    // Menus opened without a block use (Cinematic Interactions begins its scene this way) skip use().
    @SubscribeEvent public static void open(PlayerContainerEvent.Open e) {
        if (e.getEntity() instanceof ServerPlayer p && e.getContainer() instanceof EtchingMenu && CompatNet.waiting(p)) {
            p.displayClientMessage(Component.translatable("etched_plus.etch.negotiating"),true);
            p.closeContainer();
            return;
        }
        if (e.getEntity() instanceof ServerPlayer player && e.getContainer() instanceof EtchSession.Access access
                && EtchCompat.supported("EtchingMenuMixin")
                && access.etchedPlus$pos().filter(pos->get(player.serverLevel()).busy(pos)).isPresent()) {
            player.displayClientMessage(Component.translatable("etched_plus.etch.busy"),true);
            player.closeContainer();
        }
    }
    @SubscribeEvent public static void watch(ChunkWatchEvent.Watch e) {
        var data=get(e.getLevel());
        var here=data.byChunk.get(e.getPos().toLong());
        if (here==null) return;
        for (var pos:here) {
            var j=data.jobs.get(pos);
            if (j!=null && data.animating(pos)) EtchNet.send(e.getPlayer(),packet(e.getLevel(),j));
        }
    }
    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent e) {
        if (e.getEntity() instanceof ServerPlayer player) {
            var level=player.serverLevel();
            get(level).jobs.forEach((pos,j)->{
                if (get(level).animating(pos) && level.getChunkSource().chunkMap.getPlayers(new ChunkPos(pos),false).contains(player))
                    EtchNet.send(player,packet(level,j));
            });
        }
    }
    // A table replaced within one tick would otherwise let the job continue on the new table.
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void broken(net.minecraftforge.event.level.BlockEvent.BreakEvent e) {
        if (e.getLevel() instanceof ServerLevel level) get(level).markBroken(e.getPos());
    }
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void exploded(net.minecraftforge.event.level.ExplosionEvent.Detonate e) {
        if (e.getLevel() instanceof ServerLevel level) {
            var data=get(level);
            if (!data.jobs.isEmpty()) for (var pos:e.getAffectedBlocks()) data.markBroken(pos);
        }
    }
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void replaced(net.minecraftforge.event.level.BlockEvent.EntityPlaceEvent e) {
        if (e.getLevel() instanceof ServerLevel level && e.getBlockSnapshot().getReplacedBlock().is(EtchedBlocks.ETCHING_TABLE.get()))
            get(level).markBroken(e.getPos());
    }
    private void markBroken(BlockPos pos) {
        if (jobs.containsKey(pos)) {
            cancel(pos);
            broken.add(pos.immutable());
            due.remove(pos);
            nextScan=0;
        }
    }
    public static boolean locked(CompoundTag tag,long now) {
        return tag.contains(RELEASE) && now<tag.getLong(RELEASE);
    }
    @SubscribeEvent public static void join(EntityJoinLevelEvent e) {
        if (e.getLevel() instanceof ServerLevel level && e.getEntity() instanceof ItemEntity i
                && i.getPersistentData().contains(RELEASE)) get(level).restricted.add(i);
    }
    @SubscribeEvent public static void pickup(EntityItemPickupEvent e) {
        var item=e.getItem();
        if (item.level().isClientSide) return;
        var tag=item.getPersistentData();
        if (!locked(tag,item.level().getGameTime())) return;
        if (tag.hasUUID(OWNER) && !tag.getUUID(OWNER).equals(e.getEntity().getUUID())) e.setCanceled(true);
    }
    @SubscribeEvent public static void tick(TickEvent.LevelTickEvent e) {
        if (e.phase==TickEvent.Phase.END && e.level instanceof ServerLevel level) get(level).advance(level);
    }
    private void advance(ServerLevel level) {
        long now=level.getGameTime();
        restricted.removeIf(i->{
            if (i.isRemoved() || i.level()!=level) return true;
            if (locked(i.getPersistentData(),now)) return false;
            i.setTarget(null);
            i.getPersistentData().remove(RELEASE);
            i.getPersistentData().remove(OWNER);
            return true;
        });
        if (jobs.isEmpty() || now<nextScan) return;
        long next=Long.MAX_VALUE;
        for (var it=jobs.entrySet().iterator();it.hasNext();) {
            var entry=it.next();
            var pos=entry.getKey();
            Long wake=due.get(pos);
            if (wake!=null && now<wake) { next=Math.min(next,wake); continue; }
            long again=step(level,pos,entry.getValue(),now);
            if (again<0) {
                it.remove();
                unindex(pos);
                deliveries.remove(pos);
                setDirty();
                continue;
            }
            due.put(pos,again);
            next=Math.min(next,again);
        }
        nextScan=next==Long.MAX_VALUE ? now+20 : next;
    }
    // Returns the next tick this job needs attention, or -1 when it has been delivered and can be removed.
    private long step(ServerLevel level,BlockPos pos,JobData j,long now) {
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        var session=waiting.get(pos);
        if (session!=null) {
            var owner=level.getServer().getPlayerList().getPlayer(j.owner());
            var stage=session.state();
            var action=EtchRules.decide(chunk!=null,chunk==null || chunk.getBlockState(pos).is(EtchedBlocks.ETCHING_TABLE.get()),
                    owner!=null && !owner.hasDisconnected() && session.request.current(),stage);
            if (action==EtchRules.Wait.HOLD) {
                if (chunk!=null && level.random.nextInt(6)==0)
                    level.sendParticles(net.minecraft.core.particles.ParticleTypes.NOTE,pos.getX()+.5,pos.getY()+1.2,
                            pos.getZ()+.5,2,.2,.1,.2,0);
                return now+(chunk==null ? 20 : 5);
            }
            if (action==EtchRules.Wait.START) {
                var result=session.output();
                var started=new JobData(j.position(),j.owner(),j.name(),now,(int)Math.round(Config.SECONDS.get()*20),
                        EtchedMusicDiscItem.getLabelPrimaryColor(result),EtchedMusicDiscItem.getLabelSecondaryColor(result),
                        EtchedMusicDiscItem.getDiscColor(result),session.track(),result.serializeNBT(),j.disc(),j.label());
                if (promote(pos,started,()->checkpoint(level))) {
                    cancel(pos);
                    EtchNet.tracking(level,pos,packet(level,started));
                    return now+20;
                }
                if (owner!=null) owner.sendSystemMessage(Component.translatable("etched_plus.etch.save_failed"));
            } else if (owner!=null && stage==EtchRules.Stage.FAILED)
                owner.sendSystemMessage(session.error());
            cancel(pos);
        }
        if (chunk==null) return now+40;
        var delivery=deliveries.get(pos);
        if (delivery==null) {
            delivery=new Delivery(null,0);
            deliveries.put(pos,delivery);
        }
        if (j.start()>now) { // world time went backwards; restart the timer instead of waiting forever
            j=j.withStart(now);
            jobs.put(pos,j);
            setDirty();
        }
        if (delivery.stage==0) {
            boolean replaced=broken.remove(pos);
            var state=replaced ? EtchRules.Outcome.REFUND
                    : EtchRules.scan(true,()->chunk.getBlockState(pos).is(EtchedBlocks.ETCHING_TABLE.get()),now,j);
            if (state==EtchRules.Outcome.RUNNING) return Math.max(now+1,Math.min(now+20,j.start()+j.ticks()));
            if (state==EtchRules.Outcome.FINISH && ItemStack.of(j.result()).isEmpty()) state=EtchRules.Outcome.REFUND;
            if (delivery.id==null) {
                delivery=new Delivery(UUID.randomUUID(),0);
                deliveries.put(pos,delivery);
            }
            delivery.stage=state==EtchRules.Outcome.REFUND ? 2 : 1;
            setDirty();
        }
        if (!checkpoint(level)) return now+20;
        boolean refund=delivery.stage>=2;
        if (refund) {
            if (delivery.stage==2) {
                if (!pop(level,pos,ItemStack.of(j.disc()),j.owner(),delivery)) return now+20;
                delivery.stage=3;
                setDirty();
                if (!checkpoint(level)) return now+20;
            }
            if (!pop(level,pos,ItemStack.of(j.label()),j.owner(),delivery)) return now+20;
        } else {
            var result=ItemStack.of(j.result());
            var player=level.getPlayerByUUID(j.owner());
            String receipt="etched_plus:last_delivery";
            if (level.getEntity(deliveryId(delivery))!=null || player!=null &&
                    player.getPersistentData().hasUUID(receipt) && delivery.id.equals(player.getPersistentData().getUUID(receipt)))
                result=ItemStack.EMPTY;
            boolean direct=Config.EJECT.get()==Config.Eject.INVENTORY
                    || Config.PICKUP.get()>0 && !EtchCompat.supported("HopperMixin");
            if (!result.isEmpty() && direct && player!=null && player.isAlive()
                    && pos.closerToCenterThan(player.position(),8) && (player.getInventory().getFreeSlot()>=0
                    || player.getInventory().getSlotWithRemainingSpace(result)>=0)) {
                player.getInventory().add(result);
                if (result.isEmpty()) player.getPersistentData().putUUID(receipt,delivery.id);
            }
            if (!result.isEmpty() && !pop(level,pos,result,j.owner(),delivery)) return now+20;
        }
        EtchNet.tracking(level,pos,new EtchNet.End(level.dimension().location(),pos,refund));
        return -1;
    }
    // Checkpoint only this SavedData. Saving the whole dimension here would stall unrelated mods.
    private boolean checkpoint(ServerLevel level) {
        var root=level.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT);
        var dir=net.minecraft.world.level.dimension.DimensionType.getStorageFolder(level.dimension(),root);
        Path target=dir.resolve("data/etched_plus_jobs.dat");
        Path temp=target.resolveSibling("etched_plus_jobs.dat.pending");
        try {
            Files.createDirectories(target.getParent());
            var tag=new CompoundTag();
            tag.put("data",save(new CompoundTag()));
            NbtUtils.addCurrentDataVersion(tag);
            NbtIo.writeCompressed(tag,temp.toFile());
            AudioFiles.publish(temp,target);
            setDirty(false);
            return true;
        } catch (java.io.IOException | RuntimeException error) {
            com.mojang.logging.LogUtils.getLogger().error("Cannot checkpoint etching jobs",error);
            return false;
        }
    }
    private static UUID deliveryId(Delivery d) {
        return UUID.nameUUIDFromBytes((d.id+"/"+d.stage).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }
    private static boolean pop(ServerLevel level,BlockPos pos,ItemStack stack,UUID owner,Delivery d) {
        UUID id=deliveryId(d);
        if (stack.isEmpty() || level.getEntity(id)!=null) return true;
        var item=new ItemEntity(level,pos.getX()+.5,pos.getY()+(owner==null?.45:.75),pos.getZ()+.5,stack,
                (level.random.nextDouble()-.5)*.12,.22,(level.random.nextDouble()-.5)*.12);
        if (owner!=null && Config.PICKUP.get()>0) {
            item.setTarget(owner);
            item.getPersistentData().putLong(RELEASE,level.getGameTime()+Config.PICKUP.get()*20L);
            item.getPersistentData().putUUID(OWNER,owner);
        }
        item.setUUID(id);
        return level.addFreshEntity(item);
    }
}
