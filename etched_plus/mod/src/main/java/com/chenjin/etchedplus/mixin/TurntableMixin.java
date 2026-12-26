package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=JukeboxBlockEntity.class,remap=false)
abstract class TurntableMixin extends BlockEntity implements Turntable.View {
    @Shadow private long f_238695_; // tickCount
    @Shadow private long f_238572_; // recordStartedTick
    @Unique private TurntableMotion etchedPlus$motion;

    private TurntableMixin(BlockEntityType<?> type,BlockPos pos,BlockState state) { super(type,pos,state); }

    public TurntableMotion etchedPlus$turntable() {
        if (etchedPlus$motion==null) etchedPlus$motion=new TurntableMotion();
        return etchedPlus$motion;
    }

    @Override public CompoundTag getUpdateTag() {
        var box=(JukeboxBlockEntity)(Object)this;
        return Turntable.update(box.getItem(0),box.isRecordPlaying(),f_238695_-f_238572_);
    }
    @Override public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
    @Override public void handleUpdateTag(CompoundTag tag) { etchedPlus$receive(tag,true); }
    @Override public void onDataPacket(Connection connection,ClientboundBlockEntityDataPacket packet) {
        etchedPlus$receive(packet.getTag(),false);
    }
    @Unique private void etchedPlus$receive(CompoundTag tag,boolean chunk) {
        if (level!=null && level.isClientSide && tag!=null && tag.contains("etched_plus:turntable"))
            etchedPlus$turntable().accept(Turntable.read(tag),TurntableMotion.clock,chunk);
    }
    @Inject(method="m_271687_()V",at=@At("RETURN"))
    private void etchedPlus$start(CallbackInfo ci) { etchedPlus$sync(); }
    @Inject(method="m_272088_()V",at=@At("RETURN"))
    private void etchedPlus$stop(CallbackInfo ci) { etchedPlus$sync(); }

    @Unique private void etchedPlus$sync() {
        if (level!=null && !level.isClientSide)
            level.sendBlockUpdated(worldPosition,getBlockState(),getBlockState(),2);
    }
    @Override public AABB getRenderBoundingBox() { return new AABB(worldPosition).expandTowards(0,10/16.0,0); }
}
