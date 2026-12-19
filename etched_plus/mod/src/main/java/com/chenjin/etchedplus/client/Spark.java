package com.chenjin.etchedplus.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.*;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;

final class Spark extends SingleQuadParticle {
    private static final ResourceLocation SHEET=new ResourceLocation("etched_plus","textures/etching/spark.png");
    private static final ParticleRenderType TYPE=new ParticleRenderType() {
        public void begin(BufferBuilder b,TextureManager textures) {
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(GameRenderer::getParticleShader);
            RenderSystem.setShaderTexture(0,SHEET);
            b.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.PARTICLE);
        }
        public void end(Tesselator t) { t.end(); RenderSystem.depthMask(true); }
    };
    Spark(ClientLevel level,double x,double y,double z,double vx,double vy,double vz) {
        super(level,x,y,z);
        xd=vx;
        yd=vy;
        zd=vz;
        quadSize=.038f;
        lifetime=8;
        gravity=.17f;
    }
    public ParticleRenderType getRenderType() { return TYPE; }
    protected int getLightColor(float partial) { return 0xf000f0; }
    protected float getU0() { return Math.min(3,age/2)*.25f; }
    protected float getU1() { return getU0()+.25f; }
    protected float getV0() { return 0; }
    protected float getV1() { return 1; }
}
