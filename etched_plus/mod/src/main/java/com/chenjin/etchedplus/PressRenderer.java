package com.chenjin.etchedplus;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.*;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid="etched_plus",bus=Mod.EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
public final class PressRenderer implements BlockEntityRenderer<PressEntity> {
    private static final ResourceLocation PLATEN=new ResourceLocation("etched_plus","block/record_press_platen");
    private static final ResourceLocation LEVER=new ResourceLocation("etched_plus","block/record_press_lever");
    @SubscribeEvent public static void models(ModelEvent.RegisterAdditional e) {
        e.register(PLATEN);
        e.register(LEVER);
    }
    @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers e) {
        e.registerBlockEntityRenderer(PressAssets.TYPE.get(),context->new PressRenderer());
        HotPuck.clock=()->{
            var level=Minecraft.getInstance().level;
            return level==null?0:level.getGameTime();
        };
    }
    private void part(ResourceLocation id,PoseStack pose,MultiBufferSource buffers,int light,int overlay) {
        var model=Minecraft.getInstance().getModelManager().getModel(id);
        var out=buffers.getBuffer(RenderType.solid());
        var random=RandomSource.create(0);
        for (var quad:model.getQuads(null,null,random,net.minecraftforge.client.model.data.ModelData.EMPTY,RenderType.solid())) {
            float shade=switch (quad.getDirection()) {
                case UP -> 1f;
                case DOWN -> .5f;
                case EAST,WEST -> .65f;
                default -> .85f;
            };
            out.putBulkData(pose.last(),quad,shade,shade,shade,light,overlay);
        }
    }
    private void face(PoseStack pose,MultiBufferSource buffers,int light,int overlay,
                      net.minecraft.client.renderer.texture.TextureAtlasSprite sprite,int rgb,int alpha) {
        var out=buffers.getBuffer(net.minecraftforge.client.ForgeRenderTypes.ITEM_UNSORTED_TRANSLUCENT.get());
        for (int i=0;i<4;i++) {
            boolean right=i==1 || i==2,top=i>=2;
            out.vertex(pose.last().pose(),right?.5f:-.5f,top?.5f:-.5f,.032f)
                    .color(rgb>>16&255,rgb>>8&255,rgb&255,alpha)
                    .uv(right?sprite.getU1():sprite.getU0(),top?sprite.getV0():sprite.getV1())
                    .overlayCoords(overlay).uv2(light).normal(pose.last().normal(),0,0,1).endVertex();
        }
    }
    @Override public void render(PressEntity press,float partial,PoseStack pose,MultiBufferSource buffers,int light,int overlay) {
        pose.pushPose();
        pose.translate(.5,0,.5);
        var face=press.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING);
        pose.mulPose(Axis.YP.rotationDegrees(180-face.toYRot()));
        float depth=press.depth(partial);
        var stack=press.display();
        if (!stack.isEmpty()) {
            pose.pushPose();
            pose.translate(0,5.32/16,0);
            pose.mulPose(Axis.XP.rotationDegrees(-90));
            float size=stack.is(PressAssets.ROUGH.get())?.79f:.61f+.17f*depth;
            pose.scale(size,size,.55f);
            var data=press.painted();
            if (data.layers().isEmpty()) {
                Minecraft.getInstance().getItemRenderer().renderStatic(stack,ItemDisplayContext.NONE,light,overlay,
                        pose,buffers,press.getLevel(),0);
            } else {
                var atlas=Minecraft.getInstance().getTextureAtlas(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS);
                face(pose,buffers,light,overlay,atlas.apply(new ResourceLocation("etched_plus:etching/disc_top")),
                        data.color(),data.kind().equals("clear")?160:255);
                if (EtchCompat.patterns() && com.chenjin.etchedplus.client.PatternAtlas.ready()) for (var layer:data.layers())
                    face(pose,buffers,light,overlay,com.chenjin.etchedplus.client.PatternAtlas.sprite("top",layer),layer.tint(),255);
            }
            pose.popPose();
        }
        pose.translate(-.5,0,-.5);
        pose.pushPose();
        pose.translate(0,-4.4f*depth/16,0);
        part(PLATEN,pose,buffers,light,overlay);
        if (!press.template().isEmpty()) {
            pose.translate(.5,10.5/16,2.35/16);
            pose.mulPose(Axis.YP.rotationDegrees(180));
            pose.scale(.24f,.24f,.2f);
            Minecraft.getInstance().getItemRenderer().renderStatic(press.template(),ItemDisplayContext.NONE,light,overlay,
                    pose,buffers,press.getLevel(),0);
        }
        pose.popPose();
        pose.translate(3/16f,14/16f,0);
        pose.mulPose(Axis.ZP.rotationDegrees(-27*depth));
        pose.translate(-3/16f,-14/16f,0);
        part(LEVER,pose,buffers,light,overlay);
        pose.popPose();
    }
}
