package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.EtchNet;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import static com.chenjin.etchedplus.client.EtchClient.timeline;

final class EtchRenderer {
    private static final ResourceLocation TOP=texture("disc_top");
    private static final ResourceLocation ARM=texture("arm"), GROOVE=texture("groove");
    private static ResourceLocation texture(String name) {
        return new ResourceLocation("etched_plus","textures/etching/"+name+".png");
    }
    private static float facing(Direction d) {
        return switch (d) { case EAST -> -90; case WEST -> 90; case SOUTH -> 180; default -> 0; };
    }
    // Rest vector from model pivot to (4,6,7), after the model's -45 degree Y rotation.
    private static final float REST=(float)Math.toDegrees(Math.atan2(5,1))-45;
    private static void arm(PoseStack pose,double t) {
        pose.translate(-5,.75,4);
        pose.mulPose(Axis.YP.rotationDegrees(REST+(float)timeline.value("arm_yaw_deg",t)));
        pose.mulPose(Axis.ZP.rotationDegrees((float)timeline.value("arm_lift_deg",t)));
    }
    private static void orient(PoseStack pose,Direction d) {
        pose.scale(1/16f,1/16f,1/16f);
        pose.mulPose(Axis.YP.rotationDegrees(facing(d)));
    }
    static Vec3 tip(BlockPos pos,Direction d,double t) {
        var pose=new PoseStack();
        orient(pose,d);
        arm(pose,t);
        var tip=pose.last().pose().transformPosition(new Vector3f(7.25f,0,0));
        return Vec3.atLowerCornerOf(pos).add(.5+tip.x,.375+tip.y,.5+tip.z);
    }
    static void draw(PoseStack pose,Vec3 camera,EtchNet.Start job,Direction d,double t,double cue) {
        var p=job.pos();
        pose.pushPose();
        pose.translate(p.getX()+.5-camera.x,p.getY()+.375-camera.y,p.getZ()+.5-camera.z);
        orient(pose,d);
        RenderSystem.enableDepthTest();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        pose.pushPose();
        pose.translate(0,.035+timeline.value("disc_drop_px",t),0);
        pose.mulPose(Axis.YP.rotationDegrees((float)-timeline.angle(t,job.ticks())));
        float r=(float)timeline.diameter()/2;
        var matrix=pose.last().pose();
        int disc=job.disc();
        if ((disc>>>24)==0) disc|=0xff000000; // legacy RGB is opaque
        quad(matrix,TOP,-r,-r,2*r,disc);
        for (var layer:job.layers()) {
            var sprite=PatternAtlas.sprite("top",layer);
            var b=begin(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS);
            int color=0xff000000|layer.tint();
            b.vertex(matrix,-r,0,-r).uv(sprite.getU0(),sprite.getV0()).color(color).endVertex();
            b.vertex(matrix,-r,0,r).uv(sprite.getU0(),sprite.getV1()).color(color).endVertex();
            b.vertex(matrix,r,0,r).uv(sprite.getU1(),sprite.getV1()).color(color).endVertex();
            b.vertex(matrix,r,0,-r).uv(sprite.getU1(),sprite.getV0()).color(color).endVertex();
            Tesselator.getInstance().end();
        }
        float cut=clamp(timeline.value("groove_progress",t));
        float glow=clamp(timeline.value("glow",t));
        float flash=clamp(1-(t-cue)*4);
        if (cut>0) {
            float inner=.92f-.52f*cut;
            ring(matrix,r,inner,1,0x404040,(disc>>>24)/255f,true);
            if (glow>0 || flash>0) {
                RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA,GlStateManager.DestFactor.ONE);
                ring(matrix,r,inner,1,0xffaa46,.6f*glow,true);
                if (cut<1 || flash>0)
                    ring(matrix,r,inner,Math.min(.92f,inner+.3f/r),0xffe5ad,.55f*(cut<1?glow:flash),false);
                RenderSystem.defaultBlendFunc();
            }
        }
        float alpha=clamp(timeline.value("label_alpha",t));
        if (alpha>0) {
            float label=Math.min(1.8f,r*.36f);
            ring(matrix,label,.39f,1,job.primary(),alpha,false);
            ring(matrix,label,.24f,.39f,job.secondary(),alpha,false);
            ring(matrix,label,.86f,.94f,job.secondary(),alpha,false);
        }
        pose.popPose();
        arm(pose,t);
        quad(pose.last().pose(),ARM,0,-4,8,0xffffffff);
        pose.popPose();
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }
    private static float clamp(double v) { return (float)Math.max(0,Math.min(1,v)); }
    private static BufferBuilder begin(ResourceLocation texture) {
        var b=Tesselator.getInstance().getBuilder();
        if (texture!=null) {
            RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
            RenderSystem.setShaderTexture(0,texture);
            b.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX_COLOR);
        } else {
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            b.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
        }
        return b;
    }
    private static void quad(Matrix4f m,ResourceLocation texture,float x,float z,float size,int c) {
        var b=begin(texture);
        b.vertex(m,x,0,z).uv(0,0).color(c).endVertex();
        b.vertex(m,x,0,z+size).uv(0,1).color(c).endVertex();
        b.vertex(m,x+size,0,z+size).uv(1,1).color(c).endVertex();
        b.vertex(m,x+size,0,z).uv(1,0).color(c).endVertex();
        Tesselator.getInstance().end();
    }
    private static final float[] COS=new float[65],SIN=new float[65];
    static {
        for (int i=0;i<=64;i++) {
            COS[i]=(float)Math.cos(i*Math.PI/32);
            SIN[i]=(float)Math.sin(i*Math.PI/32);
        }
    }
    private static void ring(Matrix4f m,float r,float inner,float outer,int rgb,float alpha,boolean textured) {
        var b=begin(textured?GROOVE:null);
        int color=(rgb&0xffffff)|((int)(alpha*255)<<24);
        for (int i=0;i<64;i++) for (int corner=0;corner<4;corner++) {
            int k=i+(corner==1 || corner==2?1:0);
            float radius=corner<2?outer:inner;
            float x=COS[k]*radius,z=SIN[k]*radius;
            b.vertex(m,x*r,.015f,z*r);
            if (textured) b.uv(.5f+.5f*x,.5f+.5f*z);
            b.color(color).endVertex();
        }
        Tesselator.getInstance().end();
    }
}
