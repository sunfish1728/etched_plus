package com.chenjin.etchedplus.compat.cinematic;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.dyslexic.cinematic.api.client.AddonMenuStation;
import dev.dyslexic.cinematic.client.CameraRig;
import dev.dyslexic.cinematic.client.ItemPlacer;
import dev.dyslexic.cinematic.client.Picking;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import java.util.List;

// A Cinematic menu scene where items lie on the block's top face and are placed or taken by hand.
// Camera, hands and placement follow Cinematic's built-in LoomStation.
abstract class TopStation<M extends AbstractContainerMenu> extends AddonMenuStation<M> {
    protected final Vec3 top;
    private final double eye;
    protected int hoverSlot=-1, placeSlot=-1;
    protected boolean placing;
    private static volatile boolean broken;

    private static void fail(LinkageError error) {
        if (!broken) {
            broken=true;
            com.mojang.logging.LogUtils.getLogger().warn("Cinematic Interactions API error during scene; disabling scene actions",error);
        }
    }

    TopStation(BlockPos pos,Direction side,Class<M> type,int inputs,double height) {
        super(pos,side,type,inputs);
        top=new Vec3(pos.getX()+.5,pos.getY()+height,pos.getZ()+.5);
        // Keep the eye at standing height over low blocks such as the etching table.
        eye=Math.max(top.y+.72,pos.getY()+1.62);
    }

    // Slots the hand may take from or place into. Subclasses decide per slot.
    protected abstract int slots();
    protected boolean takeable(int slot) { return true; }
    protected float itemScale(int slot) { return .24f; }
    // Screen-space controls. True when the cursor is on one (world targeting is skipped).
    protected boolean panelCursor() { return false; }
    // True when the click was handled by a screen-space control.
    protected boolean panelClick(int button) { return false; }

    @Override public Vec3 center() { return top; }
    @Override public SoundEvent touchSound() { return SoundEvents.WOOD_HIT; }

    @Override public List<Vec3> approach(LocalPlayer player) {
        var stand=new Vec3(top.x+sideDirection().getStepX()*.86,player.getY(),top.z+sideDirection().getStepZ()*.86);
        return Math.hypot(stand.x-player.getX(),stand.z-player.getZ())>.06 ? List.of(stand) : List.of();
    }

    @Override public CameraRig.Pose lean() {
        var camera=new Vec3(top.x,eye,top.z).add(side().scale(.78)).add(right().scale(.06));
        var look=top.add(side().scale(-.02)).add(right().scale(.08)).add(0,.05,0).subtract(camera);
        float yaw=(float)Math.toDegrees(Math.atan2(-look.x,look.z));
        float pitch=(float)-Math.toDegrees(Math.atan2(look.y,Math.hypot(look.x,look.z)));
        return new CameraRig.Pose(camera,yaw,pitch,0);
    }

    @Override public Vec3 rest(boolean right) {
        return top.add(side().scale(.4)).add(right().scale(right?.25:-.25)).add(0,.062,0);
    }

    @Override public void clearCursor() {
        super.clearCursor();
        hoverSlot=-1;
        placeSlot=-1;
        placing=false;
    }

    @Override public void updateCursor(boolean overInventory) {
        clearCursor();
        if (broken) return;
        try {
            var menu=menu();
            if (overInventory || menu==null || moving() || panelCursor()) return;
            var hit=Picking.cursorOnPlane(top.y);
            if (hit==null || Math.abs(hit.x-top.x)>.56 || Math.abs(hit.z-top.z)>.56) return;
            var carried=menu.getCarried();
            int nearest=-1;
            double best=Double.MAX_VALUE;
            for (int i=0;i<slots();i++) {
                if (carried.isEmpty() && (slot(i).isEmpty() || !takeable(i))) continue;
                double d=hit.distanceToSqr(restPoint(i));
                if (d<best) { best=d; nearest=i; }
            }
            if (nearest<0) return;
            if (carried.isEmpty()) {
                if (best>.16*.16) return;
                hoverSlot=nearest;
                aim=restPoint(nearest);
                return;
            }
            placing=true;
            placeSlot=slotFor(carried,nearest);
            aim=restPoint(placeSlot<0?nearest:placeSlot);
        } catch (LinkageError error) {
            fail(error);
            clearCursor();
        }
    }

    @Override public Vec3 handTarget(Vec3 aim,Vec3 shoulder,boolean holding,double press) {
        var flat=new Vec3(aim.x-shoulder.x,0,aim.z-shoulder.z).normalize();
        double lift=holding?.075:.045;
        return aim.add(0,.062+lift-.06*press,0).subtract(flat.scale(.075));
    }

    @Override public Vec3 heldItemPoint(Vec3 hand,Vec3 shoulder) {
        var flat=new Vec3(hand.x-shoulder.x,0,hand.z-shoulder.z).normalize();
        return hand.add(flat.scale(.075)).add(0,-.05,0);
    }

    @Override protected void act(int button,boolean shift) {
        if (broken) return;
        try {
            if (panelClick(button)) return;
            if (placing) {
                if (placeSlot<0) { deny(); return; }
                slotClick(placeSlot,button,false);
                sound(SoundEvents.ITEM_FRAME_ADD_ITEM,.5f,1.1f);
            } else if (hoverSlot>=0) {
                slotClick(hoverSlot,0,shift);
                sound(SoundEvents.ITEM_FRAME_REMOVE_ITEM,.5f,1.1f);
            }
        } catch (LinkageError error) {
            fail(error);
        }
    }

    protected void sound(SoundEvent event,float volume,float pitch) {
        var level=Minecraft.getInstance().level;
        if (level!=null) level.playLocalSound(top.x,top.y,top.z,event,SoundSource.BLOCKS,volume,pitch,false);
    }

    @Override public void renderScene(PoseStack pose,MultiBufferSource buffers,Camera camera,int light) {
        if (broken) return;
        try {
            if (outro()) { drawLeaving(pose,buffers,camera,light); return; }
            var eyePos=camera.getPosition();
            var lying=ItemPlacer.lying(ItemPlacer.awayYaw(sideDirection()),0f);
            for (int i=0;i<slots();i++) {
                ItemStack stack=slot(i);
                if (stack.isEmpty()) continue;
                var at=restPoint(i).add(right().scale(denyShake())).add(0,.004+i*.0005,0);
                ItemPlacer.drawOriented(pose,buffers,eyePos,stack,at,lying,itemScale(i)*(i==hoverSlot?1.08f:1f),light);
            }
        } catch (LinkageError error) {
            fail(error);
        }
    }

    // Nothing extra in world space: Cinematic draws the hands and held item itself.
    @Override public void renderWorld(PoseStack pose,MultiBufferSource buffers,Vec3 camera,int light) {}
}
