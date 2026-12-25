package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.*;
import gg.moonflower.etched.common.blockentity.RadioBlockEntity;
import net.minecraft.nbt.CompoundTag;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=RadioBlockEntity.class,remap=false)
public abstract class RadioBlockEntityMixin implements RadioNet.Original {
    @Unique private String etchedPlus$link="";
    @Unique private java.util.UUID etchedPlus$id=java.util.UUID.randomUUID();
    public java.util.UUID etchedPlus$id() { return etchedPlus$id; }
    public long etchedPlus$advance() { return ++etchedPlus$revision; }
    @Unique private long etchedPlus$revision;
    public long etchedPlus$revision() { return etchedPlus$revision; }
    public String etchedPlus$source() { return etchedPlus$link; }
    public void etchedPlus$remember(String source) {
        if (!source.equals(etchedPlus$link)) etchedPlus$revision++;
        etchedPlus$link=source;
    }

    @Inject(method="m_142466_",at=@At("HEAD"))
    private void etchedPlus$loadSource(CompoundTag tag,CallbackInfo ci) {
        if (EtchCompat.radio()) {
            Cleanup.observe((RadioBlockEntity)(Object)this);
            var identity=RadioNet.identity(tag);
            etchedPlus$id=identity.id();
            etchedPlus$revision=identity.version();
            etchedPlus$link=RadioNet.original(tag);
        }
    }
    @Inject(method="m_183515_",at=@At("RETURN"))
    private void etchedPlus$saveSource(CompoundTag tag,CallbackInfo ci) {
        if (EtchCompat.radio()) {
            RadioNet.save(tag,etchedPlus$link);
            new RadioNet.Identity(etchedPlus$id,etchedPlus$revision).save(tag);
        }
    }
    @Inject(method="setUrl",at=@At("HEAD"))
    private void etchedPlus$resetSource(String url,CallbackInfo ci) {
        Cleanup.observe((RadioBlockEntity)(Object)this);
        if (!java.util.Objects.equals(((RadioBlockEntity)(Object)this).getUrl(),url)) {
            etchedPlus$revision++;
            etchedPlus$link="";
        }
    }
}
