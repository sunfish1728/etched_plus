package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.*;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import java.util.*;

@Mod.EventBusSubscriber(modid="etched_plus",value=Dist.CLIENT)
public final class EtchClient {
    private static final Map<BlockPos,Animation> jobs=new java.util.concurrent.ConcurrentHashMap<>();
    static Timeline timeline;
    // Chunk workers only query membership. Animation state stays on the client thread.
    static boolean active(BlockPos pos) { return jobs.containsKey(pos); }

    private static void remesh(BlockPos pos) {
        Minecraft.getInstance().levelRenderer.setBlocksDirty(pos.getX(),pos.getY(),pos.getZ(),
                pos.getX(),pos.getY(),pos.getZ());
    }

    @Mod.EventBusSubscriber(modid="etched_plus",value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
    public static final class Resources {
        @SubscribeEvent public static void bake(ModelEvent.ModifyBakingResult e) {
            EtchingTableModel.wrap(e);
        }
        @SubscribeEvent public static void register(RegisterClientReloadListenersEvent e) {
            EtchNet.receive=EtchClient::packet;
            e.registerReloadListener((ResourceManagerReloadListener) manager->{
                try (var reader=manager.openAsReader(new ResourceLocation("etched_plus","etching_anim/etch.json"))) {
                    timeline=Timeline.parse(reader);
                } catch (Exception ex) {
                    com.mojang.logging.LogUtils.getLogger().error("Cannot reload etching timeline",ex);
                }
            });
        }
        @SubscribeEvent public static void particles(RegisterParticleProvidersEvent e) {
            e.registerSpecial(EtchAssets.SPARK.get(),(type,level,x,y,z,vx,vy,vz)->new Spark(level,x,y,z,vx,vy,vz));
        }
    }
    private static void packet(Object packet) {
        if (packet instanceof EtchNet.Status status) EtchPanel.receive(status);
        var level=Minecraft.getInstance().level;
        if (level==null) return;
        var dim=level.dimension().location();
        if (packet instanceof EtchNet.Start start && dim.equals(start.dimension())) {
            var old=jobs.get(start.pos());
            if (old==null || !old.job.equals(start)) {
                if (old!=null) old.audio.stop();
                jobs.put(start.pos(),new Animation(start));
            }
            remesh(start.pos()); // Watch/login resync may repeat the same job.
        }
        if (packet instanceof EtchNet.End end && dim.equals(end.dimension())) {
            var old=jobs.remove(end.pos());
            if (old!=null) old.finish(Minecraft.getInstance(),end.cancelled());
            remesh(end.pos());
        }
    }
    @SubscribeEvent public static void unload(LevelEvent.Unload e) {
        if (e.getLevel().isClientSide()) {
            jobs.values().forEach(a->a.audio.stop());
            jobs.clear();
        }
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e) {
        var mc=Minecraft.getInstance();
        if (e.phase!=TickEvent.Phase.END || mc.level==null || mc.isPaused()) return;
        for (var it=jobs.values().iterator();it.hasNext();) {
            var animation=it.next();
            if (animation.tick(mc)) {
                it.remove();
                remesh(animation.job.pos());
            }
        }
    }
    @SubscribeEvent public static void render(RenderLevelStageEvent e) {
        var mc=Minecraft.getInstance();
        if (e.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES || mc.level==null || timeline==null) return;
        var camera=e.getCamera().getPosition();
        int range=mc.options.getEffectiveRenderDistance()*16;
        var buffers=mc.renderBuffers().bufferSource();
        boolean drew=false;
        for (var a:jobs.values()) {
            var pos=a.job.pos();
            if (!pos.closerToCenterThan(camera,range) || !mc.level.hasChunkAt(pos)
                    || !e.getFrustum().isVisible(new net.minecraft.world.phys.AABB(pos).inflate(.5))) continue;
            var state=mc.level.getBlockState(pos);
            if (!state.is(gg.moonflower.etched.core.registry.EtchedBlocks.ETCHING_TABLE.get())
                    || !state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) continue;
            double time=timeline.time(mc.level.getGameTime()-a.job.start()+e.getPartialTick(),a.job.ticks());
            if (time>=timeline.duration()) continue;
            EtchRenderer.draw(e.getPoseStack(),buffers,camera,a.job,state.getValue(BlockStateProperties.HORIZONTAL_FACING),time,a.cue);
            drew=true;
        }
        if (drew) EtchRenderer.flush(buffers);
    }
    private static final class Animation {
        final EtchNet.Start job;
        final EtchPlayback audio=new EtchPlayback();
        double previous=-1,carry,cue=-100;
        Animation(EtchNet.Start job) { this.job=job; }
        void finish(Minecraft mc,boolean cancelled) {
            // A short job can cross the last cue between ticks or receive End first.
            var pos=job.pos();
            if (!cancelled && previous>=0 && timeline!=null && mc.level.hasChunkAt(pos)
                    && mc.level.getBlockState(pos).is(gg.moonflower.etched.core.registry.EtchedBlocks.ETCHING_TABLE.get())
                    && pos.closerToCenterThan(mc.gameRenderer.getMainCamera().getPosition(),16))
                audio.finish(job,timeline,previous);
            audio.stop();
        }
        boolean tick(Minecraft mc) {
            var level=mc.level;
            var pos=job.pos();
            long elapsed=level.getGameTime()-job.start();
            if (elapsed>=job.ticks()) { finish(mc,false); return true; }
            if (timeline==null || elapsed<0) return false;
            double t=timeline.time(elapsed,job.ticks());
            if (previous<0 && elapsed>4) previous=t;
            boolean loaded=level.hasChunkAt(pos);
            if (!loaded || !level.getBlockState(pos).is(gg.moonflower.etched.core.registry.EtchedBlocks.ETCHING_TABLE.get())
                    || !pos.closerToCenterThan(mc.gameRenderer.getMainCamera().getPosition(),16)) audio.stop();
            else audio.tick(job,timeline,previous,t);
            for (var e:timeline.events()) {
                if (previous<e.t() && t>=e.t() && e.pop()) cue=e.t();
                if (!loaded || !Config.bool(Config.PARTICLES) || !"etch_spark".equals(e.particles()) || !e.active(t)) continue;
                var state=level.getBlockState(pos);
                if (!state.is(gg.moonflower.etched.core.registry.EtchedBlocks.ETCHING_TABLE.get())
                    || !state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) continue;
                carry+=Math.max(0,Math.min(200,e.rate_per_s()))/20;
                while (carry>=1) {
                    carry--;
                    var v=EtchRenderer.tip(pos,state.getValue(BlockStateProperties.HORIZONTAL_FACING),t);
                    level.addParticle(EtchAssets.SPARK.get(),v.x,v.y,v.z,(level.random.nextDouble()-.5)*.06,
                            .02+level.random.nextDouble()*.035,(level.random.nextDouble()-.5)*.06);
                }
            }
            previous=Math.max(t,previous);
            return false;
        }
    }
}
