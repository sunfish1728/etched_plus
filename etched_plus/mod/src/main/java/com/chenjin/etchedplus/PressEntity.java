package com.chenjin.etchedplus;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import static com.chenjin.etchedplus.PressRules.*;

public final class PressEntity extends BlockEntity {
    private ItemStack content=ItemStack.EMPTY;
    private State state=State.EMPTY;
    private int pumps;
    private long started;

    PressEntity(BlockPos pos,BlockState block) { this(PressAssets.TYPE.get(),pos,block); }
    PressEntity(net.minecraft.world.level.block.entity.BlockEntityType<?> type,BlockPos pos,BlockState block) {
        super(type,pos,block);
    }
    @Override protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.put("Content",content.save(new CompoundTag()));
        tag.putString("State",state.name());
        tag.putInt("Pumps",pumps);
        tag.putLong("Started",started);
    }
    @Override public void load(CompoundTag tag) {
        super.load(tag);
        content=ItemStack.of(tag.getCompound("Content"));
        state=content.isEmpty()?State.EMPTY:State.valueOf(tag.getString("State"));
        pumps=tag.getInt("Pumps");
        started=tag.getLong("Started");
    }
    @Override public CompoundTag getUpdateTag() { return saveWithoutMetadata(); }
    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
    private void sync() {
        setChanged();
        level.sendBlockUpdated(worldPosition,getBlockState(),getBlockState(),Block.UPDATE_CLIENTS);
    }
    public ItemStack display() { return content; }
    public float depth(float partial) {
        if (state==State.LOADED) return Math.min(.55f,.55f*pumps/Config.PUMPS.get());
        if (state!=State.PRESSING) return 0;
        float t=Math.max(0,level.getGameTime()-started+partial);
        float before=.55f*(pumps-1)/Math.max(1,pumps);
        if (t<4) return before+(1-before)*t*t/16;
        return Math.min(1,Math.max(0,(DURATION-t)/12));
    }
    private void play(SoundEvent sound,float pitch) {
        level.playSound(null,worldPosition,sound,SoundSource.BLOCKS,0.8f,pitch);
    }
    private void particles(ParticleOptions type,int count) {
        ((ServerLevel)level).sendParticles(type,worldPosition.getX()+.5,worldPosition.getY()+.36,
                worldPosition.getZ()+.5,count,.25,.04,.25,.025);
    }
    private void cool() {
        if (state!=State.LOADED) return;
        var checked=HotPuck.check(content,level);
        if (checked!=content) {
            content=checked;
            sync();
        }
    }
    static void tick(Level level,BlockPos pos,BlockState block,PressEntity press) {
        press.cool();
        if (press.state!=State.PRESSING) return;
        long elapsed=level.getGameTime()-press.started;
        if (elapsed==4) {
            press.play(PressAssets.SLAM.get(),.65f);
            press.play(PressAssets.HISS.get(),1f);
        }
        if (elapsed>=4 && elapsed<34 && elapsed%3==1) press.particles(ParticleTypes.CLOUD,5);
        if (done(press.started,level.getGameTime())) {
            press.content=VinylData.make(PressAssets.ROUGH.get(),press.content);
            press.state=State.FLASHED;
            press.sync();
        }
    }
    ItemStack removeContent() { return removeContent(Action.TAKE); }
    private ItemStack removeContent(Action action) {
        var stack=switch (output(state,action)) {
            case NONE -> ItemStack.EMPTY;
            case BLANK -> PressAssets.blank(content);
            case PUCK -> HotPuck.check(content,level);
            case ROUGH -> content;
        };
        content=ItemStack.EMPTY;
        state=State.EMPTY;
        pumps=0;
        return stack;
    }
    private void give(Player player,ItemStack stack) {
        player.getInventory().add(stack);
        if (!stack.isEmpty()) Block.popResource(level,worldPosition.above(),stack);
    }
    void click(Player player,InteractionHand hand) {
        cool();
        var offhand=player.getOffhandItem();
        if (hand==InteractionHand.MAIN_HAND && player.getMainHandItem().isEmpty() && !player.isShiftKeyDown()
                && ((state==State.EMPTY && (offhand.is(PressAssets.HOT.get()) || offhand.is(PressAssets.COLD.get())))
                || (state==State.FLASHED && TrimRecipe.shears(offhand))))
            hand=InteractionHand.OFF_HAND;
        var held=player.getItemInHand(hand);
        var checked=HotPuck.check(held,level);
        if (checked!=held) player.setItemInHand(hand,checked);
        Input input=checked.isEmpty() && player.isShiftKeyDown()?Input.TAKE:
                checked.is(PressAssets.HOT.get())?Input.HOT:checked.is(PressAssets.COLD.get())?Input.COLD:
                TrimRecipe.shears(checked)?Input.SHEARS:Input.OTHER;
        Action action=decide(state,input,pumps,Config.PUMPS.get(),content.is(PressAssets.COLD.get()),Config.PRESS_ENABLED.get());
        switch (action) {
            case WAIT -> { return; }
            case REFUSE,HINT,DISABLED -> {
                player.displayClientMessage(Component.translatable("press.etched_plus."+action.name().toLowerCase(java.util.Locale.ROOT)),true);
                return;
            }
            case INSERT -> {
                content=checked.split(1);
                state=State.LOADED;
            }
            case TAKE -> give(player,removeContent());
            case STEP,START -> {
                pumps++;
                play(PressAssets.STEP.get(),.75f+.4f*pumps/Config.PUMPS.get());
                if (action==Action.START) {
                    started=level.getGameTime();
                    state=State.PRESSING;
                }
            }
            case TRIM -> {
                InteractionHand toolHand=hand;
                checked.hurtAndBreak(toolCost(action),player,p->p.broadcastBreakEvent(toolHand));
                play(PressAssets.TRIM.get(),1f);
                particles(new BlockParticleOption(ParticleTypes.BLOCK,Blocks.BLACK_CONCRETE.defaultBlockState()),18);
                give(player,removeContent(action));
            }
        }
        sync();
    }
}
