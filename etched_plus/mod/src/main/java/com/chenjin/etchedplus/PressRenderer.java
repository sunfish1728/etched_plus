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
            // Use the synced stack so item overrides, alpha and the untinted heat overlay also apply here.
            Minecraft.getInstance().getItemRenderer().renderStatic(stack,ItemDisplayContext.NONE,light,overlay,
                    pose,buffers,press.getLevel(),0);
            pose.popPose();
        }
        pose.translate(-.5,0,-.5);
        pose.pushPose();
        pose.translate(0,-4.4f*depth/16,0);
        part(PLATEN,pose,buffers,light,overlay);
        pose.popPose();
        pose.translate(3/16f,14/16f,0);
        pose.mulPose(Axis.ZP.rotationDegrees(-27*depth));
        pose.translate(-3/16f,-14/16f,0);
        part(LEVER,pose,buffers,light,overlay);
        pose.popPose();
    }
}
