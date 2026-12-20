package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.EtchNet;
import com.chenjin.etchedplus.EtchCompat;
import com.mojang.blaze3d.vertex.*;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import static com.chenjin.etchedplus.client.EtchClient.timeline;

final class EtchRenderer {
    private static final ResourceLocation TOP=texture("disc_top");
    private static final ResourceLocation ARM=texture("arm"), GROOVE=texture("groove");
    private static final ResourceLocation WHITE=new ResourceLocation("minecraft","textures/misc/white.png");
    private static final RenderType TOP_TYPE=RenderType.entityTranslucent(TOP);
    private static final RenderType ARM_TYPE=RenderType.entityTranslucent(ARM);
    private static final RenderType GROOVE_TYPE=RenderType.entityTranslucent(GROOVE);
    private static final RenderType GROOVE_GLOW_TYPE=RenderType.eyes(GROOVE);
    private static final RenderType SOLID_TYPE=RenderType.entityTranslucent(WHITE);
    private static final RenderType GLOW_TYPE=RenderType.eyes(WHITE);
    private static final RenderType ATLAS_TYPE=RenderType.entityTranslucent(TextureAtlas.LOCATION_BLOCKS);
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
    static void flush(MultiBufferSource.BufferSource buffers) {
        buffers.endBatch(TOP_TYPE);
        buffers.endBatch(ATLAS_TYPE);
        buffers.endBatch(GROOVE_TYPE);
        buffers.endBatch(GROOVE_GLOW_TYPE);
        buffers.endBatch(SOLID_TYPE);
        buffers.endBatch(GLOW_TYPE);
        buffers.endBatch(ARM_TYPE);
    }
    static void draw(PoseStack pose,MultiBufferSource buffers,Vec3 camera,EtchNet.Start job,Direction d,double t,double cue) {
        var p=job.pos();
        pose.pushPose();
        pose.translate(p.getX()+.5-camera.x,p.getY()+.375-camera.y,p.getZ()+.5-camera.z);
        orient(pose,d);
        pose.pushPose();
        pose.translate(0,.035+timeline.value("disc_drop_px",t),0);
        pose.mulPose(Axis.YP.rotationDegrees((float)-timeline.angle(t,job.ticks())));
        float r=(float)timeline.diameter()/2;
        var last=pose.last();
        var matrix=last.pose();
        var normal=last.normal();
        int disc=job.disc();
        if ((disc>>>24)==0) disc|=0xff000000; // legacy RGB is opaque
        quad(buffers.getBuffer(TOP_TYPE),matrix,normal,0,-r,-r,2*r,0,0,1,1,disc);
        if (EtchCompat.patterns() && PatternAtlas.ready()) {
            var atlasBuf=buffers.getBuffer(ATLAS_TYPE);
            for (var layer:job.layers()) {
                var sprite=PatternAtlas.sprite("top",layer);
                int color=0xff000000|layer.tint();
                quad(atlasBuf,matrix,normal,0,-r,-r,2*r,sprite.getU0(),sprite.getV0(),sprite.getU1(),sprite.getV1(),color);
            }
        }
        float cut=clamp(timeline.value("groove_progress",t));
        float glow=clamp(timeline.value("glow",t));
        float flash=clamp(1-(t-cue)*4);
        if (cut>0) {
            float inner=.92f-.52f*cut;
            ring(buffers.getBuffer(GROOVE_TYPE),matrix,normal,r,inner,1,0x404040,(disc>>>24)/255f,true);
            if (glow>0 || flash>0) {
                ring(buffers.getBuffer(GROOVE_GLOW_TYPE),matrix,normal,r,inner,1,0xffaa46,.6f*glow,true);
                if (cut<1 || flash>0)
                    ring(buffers.getBuffer(GLOW_TYPE),matrix,normal,r,inner,Math.min(.92f,inner+.3f/r),0xffe5ad,.55f*(cut<1?glow:flash),false);
            }
        }
        float alpha=clamp(timeline.value("label_alpha",t));
        if (alpha>0) {
            float label=Math.min(1.8f,r*.36f);
            var solid=buffers.getBuffer(SOLID_TYPE);
            ring(solid,matrix,normal,label,.39f,1,job.primary(),alpha,false);
            ring(solid,matrix,normal,label,.24f,.39f,job.secondary(),alpha,false);
            ring(solid,matrix,normal,label,.86f,.94f,job.secondary(),alpha,false);
        }
        pose.popPose();
        arm(pose,t);
        var armLast=pose.last();
        quad(buffers.getBuffer(ARM_TYPE),armLast.pose(),armLast.normal(),0,0,-4,8,0,0,1,1,0xffffffff);
        pose.popPose();
    }
    private static float clamp(double v) { return (float)Math.max(0,Math.min(1,v)); }
    private static void emit(VertexConsumer b,Matrix4f m,Matrix3f n,float x,float y,float z,float u,float v,int c) {
        b.vertex(m,x,y,z)
                .color((c>>>16)&255,(c>>>8)&255,c&255,(c>>>24)&255)
                .uv(u,v)
                .overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(LightTexture.FULL_BRIGHT)
                .normal(n,0,1,0)
                .endVertex();
    }
    private static void quad(VertexConsumer b,Matrix4f m,Matrix3f n,float y,float x,float z,float size,
                             float u0,float v0,float u1,float v1,int c) {
        emit(b,m,n,x,y,z,u0,v0,c);
        emit(b,m,n,x,y,z+size,u0,v1,c);
        emit(b,m,n,x+size,y,z+size,u1,v1,c);
        emit(b,m,n,x+size,y,z,u1,v0,c);
    }
    private static final float[] COS=new float[65],SIN=new float[65];
    static {
        for (int i=0;i<=64;i++) {
            COS[i]=(float)Math.cos(i*Math.PI/32);
            SIN[i]=(float)Math.sin(i*Math.PI/32);
        }
    }
    private static void ring(VertexConsumer b,Matrix4f m,Matrix3f n,float r,float inner,float outer,int rgb,float alpha,boolean textured) {
        int color=(rgb&0xffffff)|((int)(alpha*255)<<24);
        for (int i=0;i<64;i++) for (int corner=0;corner<4;corner++) {
            int k=i+(corner==1 || corner==2?1:0);
            float radius=corner<2?outer:inner;
            float x=COS[k]*radius,z=SIN[k]*radius;
            float u=textured?.5f+.5f*x:0;
            float v=textured?.5f+.5f*z:0;
            emit(b,m,n,x*r,.015f,z*r,u,v,color);
        }
    }
}
