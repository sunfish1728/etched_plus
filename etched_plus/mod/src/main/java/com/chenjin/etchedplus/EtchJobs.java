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

@Mod.EventBusSubscriber(modid="etched_plus")
public final class EtchJobs extends SavedData {
    private static final String RELEASE="etched_plus_release";
    private final Map<BlockPos,JobData> jobs=new HashMap<>();
    private final Set<ItemEntity> restricted=Collections.newSetFromMap(new WeakHashMap<>());

    static EtchJobs get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(EtchJobs::read,EtchJobs::new,"etched_plus_jobs");
    }
    static EtchJobs read(CompoundTag tag) {
        var data=new EtchJobs();
        for (var entry:tag.getList("jobs",Tag.TAG_COMPOUND)) {
            var job=JobData.read((CompoundTag)entry);
            data.jobs.put(BlockPos.of(job.position()),job);
        }
        return data;
    }
    public CompoundTag save(CompoundTag tag) {
        var list=new ListTag();
        jobs.values().forEach(j->list.add(j.save()));
        tag.put("jobs",list);
        return tag;
    }
    boolean busy(BlockPos pos) { return jobs.containsKey(pos); }
    private static EtchNet.Start packet(ServerLevel level,JobData j) {
        return new EtchNet.Start(level.dimension().location(),BlockPos.of(j.position()),j.start(),j.ticks(),
                j.primary(),j.secondary(),VinylData.animation(j.result().getCompound("tag"),j.discColor()),j.track(),j.name(),
                VinylData.body(j.result().getCompound("tag")).layers());
    }
    void start(ServerLevel level,BlockPos pos,ServerPlayer player,EtchingMenu menu,ItemStack result,String track) {
        if (busy(pos) || !level.getBlockState(pos).is(EtchedBlocks.ETCHING_TABLE.get())) return;
        var disc=menu.getSlot(0).getItem();
        var label=menu.getSlot(1).getItem();
        var job=new JobData(pos.asLong(),player.getUUID(),player.getGameProfile().getName(),level.getGameTime(),
                (int)Math.round(Config.SECONDS.get()*20),EtchedMusicDiscItem.getLabelPrimaryColor(result),
                EtchedMusicDiscItem.getLabelSecondaryColor(result),EtchedMusicDiscItem.getDiscColor(result),track,
                result.serializeNBT(),disc.copyWithCount(1).serializeNBT(),label.copyWithCount(1).serializeNBT());
        jobs.put(pos.immutable(),job);
        setDirty();
        // No onTake or slotsChanged here. Closing returns any remaining input stacks.
        disc.shrink(1);
        label.shrink(1);
        menu.getSlot(2).set(ItemStack.EMPTY);
        player.closeContainer();
        EtchNet.tracking(level,pos,packet(level,job));
    }
    @SubscribeEvent public static void opened(PlayerContainerEvent.Open e) {
        if (e.getEntity() instanceof ServerPlayer p && e.getContainer() instanceof EtchingMenu menu && Config.ETCH.get())
            EtchNet.send(p,new EtchNet.Status(menu.containerId,0,"",EtchRules.Stage.IDLE,0,Component.empty(),
                    "","",-1,EtchRules.Source.ETCHED_NATIVE));
    }
    @SubscribeEvent public static void use(PlayerInteractEvent.RightClickBlock e) {
        if (e.getLevel() instanceof ServerLevel level && level.getBlockState(e.getPos()).is(EtchedBlocks.ETCHING_TABLE.get())
                && get(level).busy(e.getPos())) {
            e.getEntity().displayClientMessage(Component.translatable("etched_plus.etch.busy"),true);
            e.setCancellationResult(InteractionResult.CONSUME);
            e.setCanceled(true);
        }
    }
    // Menus opened without a block use (Cinematic Interactions begins its scene this way) skip use().
    @SubscribeEvent public static void open(PlayerContainerEvent.Open e) {
        if (e.getEntity() instanceof ServerPlayer player && e.getContainer() instanceof EtchSession.Access access
                && access.etchedPlus$pos().filter(pos->get(player.serverLevel()).busy(pos)).isPresent()) {
            player.displayClientMessage(Component.translatable("etched_plus.etch.busy"),true);
            player.closeContainer();
        }
    }
    @SubscribeEvent public static void watch(ChunkWatchEvent.Watch e) {
        get(e.getLevel()).jobs.forEach((pos,j)->{
            if (new ChunkPos(pos).equals(e.getPos())) EtchNet.send(e.getPlayer(),packet(e.getLevel(),j));
        });
    }
    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent e) {
        if (e.getEntity() instanceof ServerPlayer player) {
            var level=player.serverLevel();
            get(level).jobs.forEach((pos,j)->{
                if (level.getChunkSource().chunkMap.getPlayers(new ChunkPos(pos),false).contains(player))
                    EtchNet.send(player,packet(level,j));
            });
        }
    }
    public static boolean locked(CompoundTag tag,long now) {
        return tag.contains(RELEASE) && now<tag.getLong(RELEASE);
    }
    @SubscribeEvent public static void join(EntityJoinLevelEvent e) {
        if (e.getLevel() instanceof ServerLevel level && e.getEntity() instanceof ItemEntity i
                && i.getPersistentData().contains(RELEASE)) get(level).restricted.add(i);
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
            return true;
        });
        for (var it=jobs.entrySet().iterator();it.hasNext();) {
            var entry=it.next();
            var pos=entry.getKey();
            var j=entry.getValue();
            var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
            var state=EtchRules.scan(chunk!=null,()->chunk.getBlockState(pos).is(EtchedBlocks.ETCHING_TABLE.get()),now,j);
            if (state==EtchRules.Outcome.RUNNING) continue;
            it.remove();
            setDirty();
            boolean refund=state==EtchRules.Outcome.REFUND;
            if (refund) {
                pop(level,pos,ItemStack.of(j.disc()),null);
                pop(level,pos,ItemStack.of(j.label()),null);
            } else {
                var result=ItemStack.of(j.result());
                var player=level.getPlayerByUUID(j.owner());
                if (Config.EJECT.get()==Config.Eject.INVENTORY && player!=null && player.isAlive()
                        && pos.closerToCenterThan(player.position(),8) && (player.getInventory().getFreeSlot()>=0
                        || player.getInventory().getSlotWithRemainingSpace(result)>=0)) player.getInventory().add(result);
                if (!result.isEmpty()) pop(level,pos,result,j.owner());
            }
            EtchNet.tracking(level,pos,new EtchNet.End(level.dimension().location(),pos,refund));
        }
    }
    private static void pop(ServerLevel level,BlockPos pos,ItemStack stack,UUID owner) {
        var item=new ItemEntity(level,pos.getX()+.5,pos.getY()+(owner==null?.45:.75),pos.getZ()+.5,stack,
                (level.random.nextDouble()-.5)*.12,.22,(level.random.nextDouble()-.5)*.12);
        if (owner!=null && Config.PICKUP.get()>0) {
            item.setTarget(owner);
            item.getPersistentData().putLong(RELEASE,level.getGameTime()+Config.PICKUP.get()*20L);
        }
        level.addFreshEntity(item);
    }
}
