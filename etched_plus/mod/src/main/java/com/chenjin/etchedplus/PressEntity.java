package com.chenjin.etchedplus;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.*;
import net.minecraft.nbt.*;
import java.util.*;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.DyeItem;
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
    private ItemStack template=ItemStack.EMPTY;
    private final List<ItemStack> additions=new ArrayList<>();
    private final List<VinylData.Layer> paint=new ArrayList<>();
    // Additions beyond the sane cap found on load. Kept whole so an admin or the player can recover them.
    private final List<ItemStack> overflow=new ArrayList<>();
    private static final int MAX_STORED=16;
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
        if (!template.isEmpty()) tag.put("Template",template.save(new CompoundTag()));
        if (!additions.isEmpty()) {
            var items=new ListTag();
            for (var item:additions) items.add(item.save(new CompoundTag()));
            tag.put("Additions",items);
            tag.put("Paint",VinylData.BLACK.with(paint).encode());
        }
        if (!overflow.isEmpty()) {
            var spare=new ListTag();
            for (var item:overflow) spare.add(item.save(new CompoundTag()));
            tag.put("Overflow",spare);
        }
        tag.putInt("Version",2);
        tag.putString("State",state.name());
        tag.putInt("Pumps",pumps);
        tag.putLong("Started",started);
    }
    @Override public void load(CompoundTag tag) {
        super.load(tag);
        content=readStack(tag,"Content");
        template=readStack(tag,"Template");
        additions.clear();
        paint.clear();
        overflow.clear();
        try {
            var items=tag.getList("Additions",Tag.TAG_COMPOUND);
            var wrapper=new CompoundTag();
            wrapper.put(VinylData.KEY,tag.getCompound("Paint"));
            var layers=VinylData.read(wrapper).layers();
            for (int i=0;i<items.size();i++) {
                var item=ItemStack.of(items.getCompound(i));
                if (item.isEmpty()) continue;
                if (additions.size()>=MAX_STORED) { overflow.add(item); continue; }
                try {
                    add(item,i<layers.size()?layers.get(i):orphanLayer(item));
                } catch (RuntimeException error) {
                    overflow.add(item);
                }
            }
            var spare=tag.getList("Overflow",Tag.TAG_COMPOUND);
            for (int i=0;i<spare.size() && overflow.size()<256;i++) {
                var item=ItemStack.of(spare.getCompound(i));
                if (!item.isEmpty()) overflow.add(item);
            }
        } catch (RuntimeException error) {
            com.mojang.logging.LogUtils.getLogger().error("Record press additions unreadable at {}",worldPosition,error);
        }
        State parsed=State.LOADED;
        try {
            parsed=State.valueOf(tag.getString("State"));
        } catch (IllegalArgumentException error) {
            com.mojang.logging.LogUtils.getLogger().warn("Record press at {} has unknown state, falling back to loaded",worldPosition);
        }
        state=content.isEmpty()?State.EMPTY:parsed;
        // FLASHED and PRESSING need a plausible timeline. Anything else returns to a retrievable state.
        if (state==State.FLASHED && !content.is(PressAssets.ROUGH.get())) state=State.LOADED;
        pumps=Math.max(0,Math.min(64,tag.getInt("Pumps")));
        started=tag.getLong("Started");
        if (state==State.PRESSING && started<0) started=0;
    }
    private static ItemStack readStack(CompoundTag tag,String key) {
        try {
            return tag.contains(key,Tag.TAG_COMPOUND)?ItemStack.of(tag.getCompound(key)):ItemStack.EMPTY;
        } catch (RuntimeException error) {
            return ItemStack.EMPTY;
        }
    }
    @Override public CompoundTag getUpdateTag() { return saveWithoutMetadata(); }
    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
    private void sync() {
        setChanged();
        level.sendBlockUpdated(worldPosition,getBlockState(),getBlockState(),Block.UPDATE_CLIENTS);
    }
    public long pressingAge() {
        return state==State.PRESSING && level!=null ? Math.max(0,level.getGameTime()-started) : -1;
    }
    public ItemStack display() { return content; }
    ItemStack template() { return template; }
    VinylData painted() {
        var base=VinylData.body(content.getTag());
        var layers=new ArrayList<>(base.layers());
        layers.addAll(paint);
        return base.with(layers);
    }
    void add(ItemStack item,VinylData.Layer layer) {
        additions.add(item);
        paint.add(layer);
    }
    // 載入時加料多於解析出的層：補一層。紋路依物品種類（熱餅→大理石、顆粒→潑濺、染料→漩渦），顏色取自物品，未知為白 0xF9FFFE。
    private static VinylData.Layer orphanLayer(ItemStack item) {
        if (item.is(PressAssets.HOT.get()) || item.is(PressAssets.COLD.get()))
            return paint(null,VinylPattern.MARBLE,VinylData.body(item.getTag()));
        if (item.is(PressAssets.PELLETS.get()) || item.is(PressAssets.DYED.get()) || item.is(PressAssets.RESIN.get()))
            return paint(null,VinylPattern.SPLATTER,item.is(PressAssets.RESIN.get())?VinylData.CLEAR:
                    item.is(PressAssets.DYED.get())?VinylData.pellet(item):VinylData.BLACK);
        DyeColor dye=item.getItem() instanceof DyeItem d?d.getDyeColor():DyeColor.getColor(item);
        if (dye==null && item.is(DyeColor.BLACK.getTag())) dye=DyeColor.BLACK;
        if (dye==null) return paint(null,VinylPattern.SWIRL,VinylData.dyed(0xF9FFFE));
        var mix=new DyeRecipe.Mix();
        mix.dye(dye);
        return paint(null,VinylPattern.SWIRL,VinylData.dyed(mix.rgb()));
    }
    List<ItemStack> drain() {
        var result=List.copyOf(additions);
        additions.clear();
        paint.clear();
        return result;
    }
    List<ItemStack> drainOverflow() {
        var result=List.copyOf(overflow);
        overflow.clear();
        return result;
    }
    void dropAll(java.util.function.Consumer<ItemStack> drop) {
        drop.accept(removeContent());
        drain().forEach(drop);
        drainOverflow().forEach(drop);
        drop.accept(template);
        template=ItemStack.EMPTY;
    }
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
        if (press.started>level.getGameTime()) press.started=level.getGameTime(); // corrupted or future timestamp
        if (!Config.bool(Config.PRESS_ENABLED)) {
            // Disabled mid-press: stop and keep everything retrievable instead of finishing.
            press.state=State.LOADED;
            press.pumps=0;
            press.sync();
            return;
        }
        long elapsed=level.getGameTime()-press.started;
        if (elapsed==4) {
            press.play(PressAssets.SLAM.get(),.65f);
            press.play(PressAssets.HISS.get(),1f);
        }
        if (elapsed>=4 && elapsed<34 && elapsed%3==1) press.particles(ParticleTypes.CLOUD,5);
        if (done(press.started,level.getGameTime())) {
            press.content=press.painted().stack(PressAssets.ROUGH.get(),1);
            press.drain();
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
    private boolean addMaterial(Player player,ItemStack stack) {
        VinylPattern material;
        VinylData color;
        boolean cold=stack.is(PressAssets.COLD.get());
        if (cold || stack.is(PressAssets.HOT.get())) {
            material=VinylPattern.MARBLE;
            color=VinylData.body(stack.getTag());
        } else if (stack.is(PressAssets.PELLETS.get()) || stack.is(PressAssets.DYED.get()) || stack.is(PressAssets.RESIN.get())) {
            material=VinylPattern.SPLATTER;
            color=stack.is(PressAssets.RESIN.get())?VinylData.CLEAR:
                    stack.is(PressAssets.DYED.get())?VinylData.pellet(stack):VinylData.BLACK;
        } else {
            if (stack.isEmpty()) return false;
            DyeColor dye=stack.getItem() instanceof DyeItem item?item.getDyeColor():DyeColor.getColor(stack);
            if (dye==null && stack.is(DyeColor.BLACK.getTag())) dye=DyeColor.BLACK;
            if (dye==null) return false;
            material=VinylPattern.SWIRL;
            var mix=new DyeRecipe.Mix();
            mix.dye(dye);
            color=VinylData.dyed(mix.rgb());
        }
        var result=addition(cold || content.is(PressAssets.COLD.get()),pumps,painted().layers().size(),Config.MAX_LAYERS.get());
        if (result==Addition.ACCEPT) {
            add(stack.split(1),paint(PressAssets.pattern(template),material,color));
            sync();
        } else player.displayClientMessage(Component.translatable("press.etched_plus."+result.name().toLowerCase(Locale.ROOT)),true);
        return true;
    }
    // 蹲下空手取模板：只有台上沒有餅或毛邊唱片、且不在壓製中時才取回。
    static boolean takesTemplate(boolean sneaking,boolean handEmpty,ItemStack content,State state,ItemStack template) {
        return sneaking && handEmpty && content.isEmpty() && state!=State.PRESSING && !template.isEmpty();
    }
    // 放模板：創造模式只複製一份，不扣手上的模板；生存模式照舊扣一個。
    static ItemStack takeOne(ItemStack held,boolean creative) {
        return creative?held.copyWithCount(1):held.split(1);
    }
    void click(Player player,InteractionHand hand) {
        cool();
        var offhand=player.getOffhandItem();
        if (hand==InteractionHand.MAIN_HAND && player.getMainHandItem().isEmpty() && !player.isShiftKeyDown()
                && (PressAssets.pattern(offhand)!=null
                || ((state==State.LOADED || state==State.PRESSING) && !offhand.isEmpty())
                || (state==State.EMPTY && (offhand.is(PressAssets.HOT.get()) || offhand.is(PressAssets.COLD.get())))
                || (state==State.FLASHED && TrimRecipe.shears(offhand))))
            hand=InteractionHand.OFF_HAND;
        var held=player.getItemInHand(hand);
        var checked=HotPuck.check(held,level);
        if (checked!=held) player.setItemInHand(hand,checked);
        boolean enabled=Config.bool(Config.PRESS_ENABLED);
        // Retrieval of a stored template stays available when the press is disabled.
        if (takesTemplate(player.isShiftKeyDown(),checked.isEmpty(),content,state,template)) {
            give(player,template);
            template=ItemStack.EMPTY;
            sync();
            return;
        }
        if (enabled) {
            if (PressAssets.pattern(checked)!=null) {
                var old=template;
                template=takeOne(checked,player.getAbilities().instabuild);
                if (!old.isEmpty()) give(player,old);
                sync();
                return;
            }
            if ((state==State.LOADED || state==State.PRESSING) && addMaterial(player,checked)) return;
        }
        if (state==State.EMPTY && checked.isEmpty() && player.isShiftKeyDown() && (!additions.isEmpty() || !overflow.isEmpty())) {
            // Leftovers without a base disc (damaged data) must still be recoverable.
            for (var item:drain()) give(player,item);
            for (var item:drainOverflow()) give(player,item);
            sync();
            return;
        }
        Input input=checked.isEmpty() && player.isShiftKeyDown()?Input.TAKE:
                checked.is(PressAssets.HOT.get())?Input.HOT:checked.is(PressAssets.COLD.get())?Input.COLD:
                TrimRecipe.shears(checked)?Input.SHEARS:Input.OTHER;
        Action action=decideWithRetrieval(state,input,pumps,Config.PUMPS.get(),content.is(PressAssets.COLD.get()),enabled);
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
            case TAKE -> {
                give(player,removeContent());
                for (var item:drain()) give(player,item);
                for (var item:drainOverflow()) give(player,item);
            }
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
