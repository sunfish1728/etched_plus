package com.chenjin.etchedplus;

import com.chenjin.etchedplus.boot.MixinPrecheck;
import com.chenjin.etchedplus.client.TurntableRenderer;
import com.google.gson.*;
import net.minecraft.nbt.*;
import net.minecraft.world.item.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import static com.chenjin.etchedplus.TurntableMotion.*;

public final class PhaseTwentyFiveCheck {
    public static void main(String[] args) throws Exception {
        hooks();
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        assets();
        tags();
        timeline();
    }

    private static void tags() {
        // A vanilla stand-in permits a real ItemStack round trip without registering mods.
        var disc=new ItemStack(Items.STICK);
        var tag=disc.getOrCreateTag();
        tag.putString("owner","private".repeat(5000));
        tag.putInt("DiscColor",0x793239);
        var label=disc.getOrCreateTagElement("LabelColor");
        label.putInt("Primary",0x123456);
        label.putInt("Secondary",0x654321);
        label.putString("secret","private");
        var music=new ListTag();
        for (int i=0;i<100;i++) music.add(label.copy());
        tag.put("Music",music);
        var before=tag.copy();
        var root=Turntable.update(disc,true,87);
        assert tag.equals(before);
        assert root.getAllKeys().equals(Set.of(Turntable.KEY));
        assert !root.toString().contains("private") && !root.toString().contains("Music");
        var data=Turntable.read(root);
        assert data.playing() && data.elapsed()==87 && data.length()==0;
        var paint=TurntableRenderer.paint(data);
        assert paint.body().color()==0x793239;
        assert paint.primary()==0x123456 && paint.secondary()==0x654321 : paint;
        var layers=new ListTag();
        for (int i=0;i<100;i++) {
            var layer=label.copy();
            layer.putString("pattern","etched_plus:marble");
            layer.putInt("color",0x990000);
            layers.add(layer);
        }
        var vinyl=VinylData.CLEAR.encode();
        vinyl.put("layers",layers);
        tag.put(VinylData.KEY,vinyl);
        root=Turntable.update(disc,true,1);
        assert root.toString().length()<1024 && !root.toString().contains("private");
        paint=TurntableRenderer.paint(Turntable.read(root));
        assert paint.body().kind().equals("clear") && paint.body().layers().size()==6;
        assert paint.body().layers().get(0).equals(new VinylData.Layer(VinylPattern.MARBLE,0x990000,false));
        disc.getOrCreateTagElement("display").putInt("color",0x345678);
        assert TurntableRenderer.paint(Turntable.read(Turntable.update(disc,true,1))).body().color()==0x345678;
        var records=new ListTag();
        records.add(disc.save(new CompoundTag()));
        records.add(new ItemStack(Items.MUSIC_DISC_CAT).save(new CompoundTag()));
        tag.put("Records",records);
        root=Turntable.update(disc,true,0);
        assert !root.toString().contains("Records");
        var vanilla=Turntable.read(Turntable.update(new ItemStack(Items.MUSIC_DISC_CAT),false,22));
        assert !vanilla.playing() && vanilla.length()==((RecordItem)Items.MUSIC_DISC_CAT).getLengthInTicks();
        assert vanilla.disc().is(Items.MUSIC_DISC_CAT) && !vanilla.disc().hasTag();
        assert TurntableRenderer.label(new int[]{0})==TurntableRenderer.BLACK;
        paint=TurntableRenderer.label(new int[]{0xff332211,0xffccbb99});
        assert paint.primary()==0x99bbcc && paint.secondary()==0x112233 && paint.body()==VinylData.BLACK;
        assert Turntable.read(Turntable.update(ItemStack.EMPTY,false,1)).disc().isEmpty();
    }

    private static void timeline() {
        var m=new TurntableMotion();
        var song=new Turntable(ItemStack.EMPTY,true,0,200);
        m.accept(song,100,false);
        m.sample(100,false);
        assert m.drop()==2 && m.yaw()==REST;
        for (int t=1;t<=18;t++) {
            m.sample(100+t,false);
            assert m.lift()==LIFT;
            if (t>=8) assert m.drop()==0;
        }
        m.sample(200,false);
        assert m.lift()==0 && Math.abs(m.yaw()-(IN+OUT)/2)<.001;
        float spin=m.spin();
        m.sample(200,false);
        assert m.spin()==spin;
        m.sample(201,false);
        assert m.spin()==spin+10;
        m.sample(300,false);
        assert Math.abs(m.yaw()-OUT)<.001;
        m.sample(305,false);
        assert m.lift()==LIFT && Math.abs(m.yaw()-OUT)<.001;
        m.sample(316,false);
        spin=m.spin();
        m.sample(400,false);
        assert m.spin()==spin && Math.abs(m.yaw()-REST)<.001;
        m.accept(song,400,true);
        m.sample(400,false);
        assert m.drop()==0 && m.lift()==0 && Math.abs(m.yaw()-IN)<.001;
        var album=new Turntable(ItemStack.EMPTY,true,50,0);
        m.accept(album,400,true);
        m.sample(400,true);
        m.sample(401,false);        // next track starts within the grace period
        m.sample(405,true);
        m.sample(24500,true);       // longer than the bound, still audible
        m.sample(24501,false);      // a track change after the bound is not the end either
        m.sample(24505,true);
        assert m.lift()==0 && m.yaw()>IN;
        m.sample(24506,false);
        m.sample(24516,false);
        m.sample(24535,false);
        assert Math.abs(m.yaw()-REST)<.001;
        m.accept(song,24600,false); // never audible here: the length decides
        m.sample(24700,false);
        assert m.lift()==0;
        m.sample(24801,false);
        m.sample(24830,false);
        assert Math.abs(m.yaw()-REST)<.001;
        m.accept(song,600,false);   // slow download: active past the known length
        m.sample(600,true);
        m.sample(850,true);
        assert Math.abs(m.yaw()-OUT)<.001 && m.lift()==0;
        float before=m.yaw();
        spin=m.spin();
        m.accept(song,850,false);   // swapped in one tick: no snap, arm lifts first
        m.sample(850,true);
        assert m.yaw()==before && m.spin()==spin;
        m.sample(852,true);
        assert m.yaw()==before && m.lift()==LIFT;
        m.accept(song,600,false);
        m.sample(851,true);
        m.accept(new Turntable(ItemStack.EMPTY,false,0,0),852,false);
        m.sample(858,false);
        assert m.lift()==LIFT && m.yaw()>REST;
        m.sample(870,false);
        assert Math.abs(m.yaw()-REST)<.001;
        m.accept(new Turntable(ItemStack.EMPTY,true,100,200),900,true);
        m.sample(900,false);
        assert Math.abs(m.yaw()-(IN+OUT)/2)<.001 && m.lift()==0 && m.drop()==0;
        m.accept(new Turntable(ItemStack.EMPTY,true,24001,0),900,true);
        m.sample(900,false);
        assert m.yaw()==REST;
    }

    private static void hooks() throws Exception {
        var node=new ClassNode();
        try (var in=PhaseTwentyFiveCheck.class.getResourceAsStream("/net/minecraft/world/level/block/entity/JukeboxBlockEntity.class")) {
            new ClassReader(in).accept(node,0);
        }
        for (var f:node.fields) {
            if (f.name.equals("tickCount")) f.name="f_238695_";
            if (f.name.equals("recordStartedTick")) f.name="f_238572_";
        }
        for (var method:node.methods) {
            if (method.name.equals("startPlaying")) method.name="m_271687_";
            if (method.name.equals("stopPlaying")) method.name="m_272088_";
        }
        assert MixinPrecheck.precheck("TurntableMixin",node).isEmpty();
        node.fields.clear();
        assert !MixinPrecheck.precheck("TurntableMixin",node).isEmpty();
        var source=Files.readString(Path.of("src/main/java/com/chenjin/etchedplus/mixin/TurntableMixin.java"));
        assert !source.contains("saveAdditional") && !source.contains("m_183515_");
    }

    private static void assets() throws Exception {
        Path root=Path.of("src/main/resources/assets/etched_plus");
        for (String part:List.of("body","deck","horn","item","item_horn","platter","tonearm","record"))
            assert Files.isRegularFile(root.resolve("models/block/turntable/"+part+".json"));
        for (String dir:List.of("models","textures")) try (var files=Files.list(root.resolve(dir+"/block/turntable"))) {
            for (var path:files.toList()) {
                String name=path.getFileName().toString();
                assert !name.matches(".*(black|marble|swirl|clear|stars).*");
                if (name.endsWith(".png")) {
                    assert ImageIO.read(path.toFile())!=null;
                    continue;
                }
                String json=Files.readString(path);
                assert net.minecraft.client.renderer.block.model.BlockModel.fromString(json)!=null;
                var model=JsonParser.parseString(json).getAsJsonObject();
                var textures=model.getAsJsonObject("textures");
                for (var entry:textures.entrySet())
                    assert Files.isRegularFile(root.resolve("textures/"+entry.getValue().getAsString().split(":")[1]+".png"));
                var parts=model.getAsJsonArray("elements");
                if (name.equals("body.json")) assert parts.size()==1 && parts.get(0).getAsJsonObject()
                        .getAsJsonArray("to").get(1).getAsInt()==16;
                for (var part:parts) for (var face:part.getAsJsonObject().getAsJsonObject("faces").entrySet())
                    assert textures.has(face.getValue().getAsJsonObject().get("texture").getAsString().substring(1));
            }
        }
        for (String sprite:List.of("groove","primary","secondary","hole")) {
            var image=ImageIO.read(root.resolve("textures/block/turntable/"+sprite+".png").toFile());
            assert image.getWidth()==32 && image.getHeight()==32;
        }
    }
}
