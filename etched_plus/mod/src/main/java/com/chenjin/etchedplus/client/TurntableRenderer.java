package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.*;
import com.mojang.blaze3d.vertex.*;
import com.mojang.math.Axis;
import gg.moonflower.etched.core.mixin.client.LevelRendererAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.JukeboxBlock;
import net.minecraft.world.level.block.entity.*;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ForgeRenderTypes;
import net.minecraftforge.client.event.*;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import java.util.*;
import static com.chenjin.etchedplus.client.TurntableModels.*;

@Mod.EventBusSubscriber(modid="etched_plus",bus=Mod.EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
public final class TurntableRenderer implements BlockEntityRenderer<JukeboxBlockEntity> {
    private static final ResourceLocation TOP=new ResourceLocation("etched_plus","etching/disc_top"),
            GROOVE=id("groove"),PRIMARY=id("primary"),SECONDARY=id("secondary"),HOLE=id("hole");
    public record Paint(VinylData body,int primary,int secondary) {}
    public static final Paint BLACK=new Paint(VinylData.BLACK,0xf5c45c,0xa54025);
    private static final Map<Item,Paint> LABELS=new IdentityHashMap<>();
    private static final Map<Turntable,Paint> PAINT=new WeakHashMap<>();
    private final RandomSource random=RandomSource.create(0);

    @SubscribeEvent public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(BlockEntityType.JUKEBOX,c->new TurntableRenderer());
    }
    @SubscribeEvent public static void reload(ModelEvent.BakingCompleted event) {
        LABELS.clear();
        PAINT.clear();
    }
    // Turning the records slider to 0 stops the sound for good, but vanilla keeps calling it active.
    private static boolean active(Minecraft mc,net.minecraft.client.resources.sounds.SoundInstance sound) {
        return sound!=null && mc.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.RECORDS)>0
                && mc.getSoundManager().isActive(sound);
    }
    // Track album transitions even when the player looks away from the block.
    static void listen(Minecraft mc) {
        if (mc.level==null || mc.isPaused() || !(mc.levelRenderer instanceof LevelRendererAccessor accessor)
                || !EtchCompat.supported("TurntableMixin")) return;
        var records=accessor.getPlayingRecords();
        if (records.isEmpty()) return;
        for (var entry:records.entrySet()) {
            var pos=entry.getKey();
            var sound=entry.getValue();
            if (active(mc,sound) && mc.level.hasChunkAt(pos)
                    && mc.level.getBlockEntity(pos) instanceof Turntable.View view)
                view.etchedPlus$turntable().heard();
        }
    }

    @Override public int getViewDistance() { return 64; }

    public static Paint paint(Turntable data) {
        ItemStack stack=data.disc();
        if (stack.isEmpty()) return BLACK;
        if (stack.getItem() instanceof RecordItem)
            return LABELS.computeIfAbsent(stack.getItem(),item->sample(stack));
        return new Paint(VinylData.body(stack.getTag()),VinylModels.etchedColor(stack,1),VinylModels.etchedColor(stack,2));
    }

    private static Paint sample(ItemStack stack) {
        try {
            var sprite=Minecraft.getInstance().getItemRenderer().getModel(stack,null,null,0).getParticleIcon();
            int size=sprite.contents().width();
            if (size!=sprite.contents().height() || size<8 || size>512 ||
                    sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation())) return BLACK;
            // Sample a fixed grid around the label, skipping the transparent hole.
            int[] pixels=new int[16];
            for (int i=0;i<16;i++) pixels[i]=sprite.getPixelRGBA(0,(13+2*(i%4))*size/32,(13+2*(i/4))*size/32);
            return label(pixels);
        } catch (RuntimeException ignored) { return BLACK; }
    }

    public static Paint label(int[] pixels) {
        int bright=0,dark=0,max=-1,min=766;
        for (int pixel:pixels) {
            if ((pixel>>>24)<128) continue;
            int rgb=Integer.reverseBytes(pixel)>>>8;
            int value=(rgb>>16)+(rgb>>8&255)+(rgb&255);
            if (value>max) { max=value; bright=rgb; }
            if (value<min) { min=value; dark=rgb; }
        }
        if (max<60) return BLACK;
        return new Paint(VinylData.BLACK,bright,max-min<48?(bright&0xfefefe)>>1:dark);
    }

    @Override public void render(JukeboxBlockEntity box,float partial,PoseStack pose,MultiBufferSource buffers,
                                 int light,int overlay) {
        var level=box.getLevel();
        if (level==null || !Config.bool(Config.TURNTABLE)
                || !box.getBlockState().is(net.minecraft.world.level.block.Blocks.JUKEBOX)) return;
        var pos=box.getBlockPos();
        var above=pos.above();
        var cap=level.getBlockState(above);
        if (cap.isSolidRender(level,above)) return;
        light=LevelRenderer.getLightColor(level,above);
        var mc=Minecraft.getInstance();
        double now=TurntableMotion.clock+(double)partial;
        boolean disc=box.getBlockState().getValue(JukeboxBlock.HAS_RECORD);
        float spin=disc?(float)(now*10%360):0,drop=0;
        float yaw=disc?TurntableMotion.IN:TurntableMotion.REST,lift=disc?0:TurntableMotion.LIFT;
        Paint paint=BLACK;
        if (EtchCompat.supported("TurntableMixin") && box instanceof Turntable.View view) {
            var motion=view.etchedPlus$turntable();
            if (motion.data()!=null && (!disc || !motion.data().disc().isEmpty())) {
                var sound=mc.levelRenderer instanceof LevelRendererAccessor accessor?
                        accessor.getPlayingRecords().get(pos):null;
                motion.sample(now,active(mc,sound));
                yaw=motion.yaw();
                lift=motion.lift();
                drop=motion.drop();
                spin=motion.spin();
                if (disc) paint=PAINT.computeIfAbsent(motion.data(),TurntableRenderer::paint);
            }
        }
        var solid=buffers.getBuffer(RenderType.solid());
        part(DECK,pose,solid,light,overlay,0xffffff,255);
        if (Config.bool(Config.HORN)) part(HORN,pose,solid,light,overlay,0xffffff,255);
        pose.pushPose();
        pose.translate(14.65/16,lift/16,1.85/16);
        pose.mulPose(Axis.YN.rotationDegrees(yaw));
        pose.translate(-14.65/16,0,-1.85/16);
        part(ARM,pose,solid,light,overlay,0xffffff,255);
        pose.popPose();
        pose.pushPose();
        pose.translate(.5,0,.5);
        pose.mulPose(Axis.YN.rotationDegrees(spin));
        pose.translate(-.5,0,-.5);
        part(PLATTER,pose,solid,light,overlay,0xffffff,255);
        if (disc) {
            pose.translate(0,drop/16,0);
            var out=buffers.getBuffer(ForgeRenderTypes.ITEM_UNSORTED_TRANSLUCENT.get());
            var atlas=mc.getTextureAtlas(TextureAtlas.LOCATION_BLOCKS);
            int alpha=paint.body.kind().equals("clear")?128:255;
            part(RECORD,pose,out,light,overlay,paint.body.color(),alpha);
            face(pose,out,light,overlay,atlas.apply(TOP),paint.body.color(),alpha);
            if (EtchCompat.patterns() && PatternAtlas.ready()) for (var layer:paint.body.layers())
                face(pose,out,light,overlay,PatternAtlas.sprite("top",layer),layer.tint(),255);
            face(pose,out,light,overlay,atlas.apply(GROOVE),0xffffff,255);
            face(pose,out,light,overlay,atlas.apply(PRIMARY),paint.primary,255);
            face(pose,out,light,overlay,atlas.apply(SECONDARY),paint.secondary,255);
            face(pose,out,light,overlay,atlas.apply(HOLE),0xffffff,255);
        }
        pose.popPose();
    }

    private void part(ResourceLocation id,PoseStack pose,VertexConsumer out,int light,int overlay,int rgb,int alpha) {
        var model=Minecraft.getInstance().getModelManager().getModel(id);
        var quads=model.getQuads(null,null,random,ModelData.EMPTY,RenderType.solid());
        var last=pose.last();
        for (int i=0;i<quads.size();i++) {
            var quad=quads.get(i);
            var dir=quad.getDirection();
            float shade=switch (dir) { case UP->1; case DOWN->.5f; case EAST,WEST->.65f; default->.85f; };
            // Static block quads. Stream positions and atlas UVs without per-quad light/colour arrays.
            int[] vertices=quad.getVertices();
            for (int v=0;v<4;v++) {
                int k=v*(vertices.length/4);
                out.vertex(last.pose(),Float.intBitsToFloat(vertices[k]),Float.intBitsToFloat(vertices[k+1]),
                                Float.intBitsToFloat(vertices[k+2]))
                        .color((int)((rgb>>16&255)*shade),(int)((rgb>>8&255)*shade),(int)((rgb&255)*shade),alpha)
                        .uv(Float.intBitsToFloat(vertices[k+4]),Float.intBitsToFloat(vertices[k+5]))
                        .overlayCoords(overlay).uv2(light)
                        .normal(last.normal(),dir.getStepX(),dir.getStepY(),dir.getStepZ()).endVertex();
            }
        }
    }

    private void face(PoseStack pose,VertexConsumer out,int light,int overlay,TextureAtlasSprite sprite,int rgb,int alpha) {
        for (int i=0;i<4;i++) {
            boolean right=i==1 || i==2,north=i>=2;
            out.vertex(pose.last().pose(),(right?14.875f:1.125f)/16,17.5f/16,(north?1.125f:14.875f)/16)
                    .color(rgb>>16&255,rgb>>8&255,rgb&255,alpha)
                    .uv(right?sprite.getU1():sprite.getU0(),north?sprite.getV0():sprite.getV1())
                    .overlayCoords(overlay).uv2(light).normal(pose.last().normal(),0,1,0).endVertex();
        }
    }
}
