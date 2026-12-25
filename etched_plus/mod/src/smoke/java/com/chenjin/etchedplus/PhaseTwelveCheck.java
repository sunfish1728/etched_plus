package com.chenjin.etchedplus;

import com.chenjin.etchedplus.client.RecordGain;
import com.chenjin.etchedplus.compat.cinematic.CinematicScenes;
import com.chenjin.etchedplus.compat.cinematic.StationIds;
import com.google.gson.JsonParser;
import gg.moonflower.etched.common.menu.AlbumJukeboxMenu;
import gg.moonflower.etched.common.menu.EtchingMenu;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

// Cinematic Interactions compatibility: ids, guards and loading without the mod.
public final class PhaseTwelveCheck {
    private static final Path ROOT=Path.of("src/main/resources/assets/etched_plus");
    private static final String CINEMATIC="dev/dyslexic/cinematic/";
    private static final String COMPAT="com/chenjin/etchedplus/compat/cinematic/";

    public static void main(String[] args) throws Exception {
        definitions();
        Path classes=Path.of(EtchedPlus.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        int scanned=references(classes);
        if (com.chenjin.etchedplus.compat.cinematic.StationIds.ENABLED) {
            guarded(classes.resolve("com/chenjin/etchedplus/EtchedPlus.class"),"CinematicStations");
            guarded(classes.resolve("com/chenjin/etchedplus/VinylModels.class"),"CinematicScenes");
        }
        withoutCinematic();
        config();
        volume();
        scenes();
        System.out.println("Phase twelve definitions, "+scanned+" classes, guards and Cinematic-free loading passed");
    }

    private static void definitions() {
        assert StationIds.ETCHING_BLOCK.equals(new ResourceLocation("etched","etching_table"));
        assert StationIds.ALBUM_BLOCK.equals(new ResourceLocation("etched","album_jukebox"));
        assert StationIds.ETCHING.getNamespace().equals("etched_plus") && StationIds.ALBUM.getNamespace().equals("etched_plus");
        assert !StationIds.ETCHING.equals(StationIds.ALBUM);
        assert StationIds.ETCHING_MENU==EtchingMenu.class && StationIds.ALBUM_MENU==AlbumJukeboxMenu.class;
        assert StationIds.ETCHING_INPUTS==2 && StationIds.ALBUM_INPUTS==9;
        // The ids name real Etched blocks.
        var loader=PhaseTwelveCheck.class.getClassLoader();
        for (var block:List.of(StationIds.ETCHING_BLOCK,StationIds.ALBUM_BLOCK))
            assert loader.getResource("assets/etched/blockstates/"+block.getPath()+".json")!=null : block;
        // Cinematic rejects null or vertical sides; the front comes first.
        for (var facing:new Direction[]{null,Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST,Direction.UP}) {
            var sides=StationIds.sides(facing);
            assert sides.size()==4 && new HashSet<>(sides).size()==4 : facing;
            assert sides.stream().allMatch(d->d!=null && d.getAxis().isHorizontal()) : facing;
            if (facing!=null && facing.getAxis().isHorizontal()) assert sides.get(0)==facing;
        }
    }

    // Only compat/cinematic may name Cinematic classes, and only the mod and client setup classes
    // may name the Cinematic entry points.
    private static int references(Path classes) throws Exception {
        int scanned=0;
        boolean stations=false,scenes=false;
        try (var files=Files.walk(classes)) {
            for (Path file:files.filter(p->p.toString().endsWith(".class")).toList()) {
                String name=classes.relativize(file).toString().replace('\\','/');
                String bytes=Files.readString(file,StandardCharsets.ISO_8859_1);
                boolean inCompat=name.startsWith(COMPAT);
                if (bytes.contains(CINEMATIC)) assert inCompat && !name.startsWith(COMPAT+"StationIds") : name;
                if (!inCompat && bytes.contains(COMPAT)) {
                    boolean mod=name.equals("com/chenjin/etchedplus/EtchedPlus.class");
                    boolean client=name.equals("com/chenjin/etchedplus/VinylModels.class");
                    assert mod || client : name;
                    // Client scenes never from the common mod class; station classes only through the entry points.
                    assert !mod || !bytes.contains(COMPAT+"CinematicScenes") : name;
                    assert !bytes.contains(COMPAT+"EtchingStation") && !bytes.contains(COMPAT+"AlbumJukeboxStation")
                            && !bytes.contains(COMPAT+"TopStation") : name;
                    stations|=mod && bytes.contains(COMPAT+"CinematicStations");
                    scenes|=client && bytes.contains(COMPAT+"CinematicScenes");
                }
                scanned++;
            }
        }
        // Support switched off: the constant-false gate compiles the entry calls away entirely.
        boolean on=com.chenjin.etchedplus.compat.cinematic.StationIds.ENABLED;
        assert on ? stations && scenes : !stations && !scenes;
        assert scanned>50;
        return scanned;
    }

    // Every call into compat/cinematic sits behind ModList.isLoaded("cinematic") in the same method.
    private static void guarded(Path file,String target) throws Exception {
        var node=new ClassNode();
        new ClassReader(Files.readAllBytes(file)).accept(node,0);
        int calls=0;
        for (var method:node.methods) {
            boolean literal=false,checked=false;
            for (var insn:method.instructions) {
                if (insn instanceof LdcInsnNode ldc && "cinematic".equals(ldc.cst)) literal=true;
                if (insn instanceof MethodInsnNode m && m.name.equals("isLoaded") && literal) checked=true;
                if (insn instanceof MethodInsnNode m && m.owner.equals(COMPAT+target)) {
                    assert checked && m.getOpcode()==Opcodes.INVOKESTATIC : node.name+"."+method.name;
                    calls++;
                }
            }
        }
        assert calls==1 : node.name+" "+calls;
    }

    // Load the mod classes from a class path without Cinematic, as in a game without it.
    private static void withoutCinematic() throws Exception {
        var urls=new ArrayList<URL>();
        boolean hidden=false;
        for (String entry:System.getProperty("java.class.path").split(File.pathSeparator)) {
            if (new File(entry).getName().startsWith("cinematic")) { hidden=true; continue; }
            urls.add(new File(entry).toURI().toURL());
        }
        assert hidden : "cinematic jar not on the smoke class path";
        try (var loader=new URLClassLoader(urls.toArray(URL[]::new),ClassLoader.getPlatformClassLoader()) {
            @Override protected Class<?> loadClass(String name,boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("dev.dyslexic.cinematic.")) throw new ClassNotFoundException(name);
                return super.loadClass(name,resolve);
            }
        }) {
            // Initialising links and verifies the class, which fails if it needs a Cinematic type.
            for (String name:List.of("EtchedPlus","VinylModels","compat.cinematic.StationIds"))
                Class.forName("com.chenjin.etchedplus."+name,true,loader);
            // These start game logging when initialised; their members must still resolve.
            for (String name:List.of("EtchJobs","client.EtchPanel","EtchSession$Access"))
                Class.forName("com.chenjin.etchedplus."+name,false,loader).getDeclaredMethods();
            // The entry points themselves need Cinematic, which is why they are only reached behind the guard.
            for (String entry:List.of("CinematicStations","CinematicScenes")) {
                try {
                    Class.forName("com.chenjin.etchedplus.compat.cinematic."+entry,true,loader)
                            .getMethod("register").invoke(null);
                    assert false : entry+" ran without Cinematic";
                } catch (InvocationTargetException expected) {
                    assert expected.getCause() instanceof LinkageError : expected.getCause();
                } catch (LinkageError expected) {
                    // Verification may already need the missing types.
                }
            }
        }
    }

    private static void config() throws Exception {
        assert !StationIds.ENABLED;
        var legacy=com.electronwill.nightconfig.core.CommentedConfig.inMemory();
        legacy.set("compat.cinematicInteractions",true);
        legacy.set("compat."+Config.DYNAMIC_LIGHTS.getPath().get(1),false);
        Config.CLIENT.correct(legacy);
        assert !legacy.contains("compat.cinematicInteractions");
        assert Boolean.FALSE.equals(legacy.get(Config.DYNAMIC_LIGHTS.getPath()));
        assert !Config.CLIENT.getValues().contains(List.of("compat","cinematicInteractions"));
        assert EtchSession.Access.class.getMethod("etchedPlus$pos")!=null;
        for (String locale:List.of("zh_tw","zh_cn","en_us")) {
            var lang=JsonParser.parseString(Files.readString(ROOT.resolve("lang/"+locale+".json"))).getAsJsonObject();
            for (String key:List.of("etched_plus.cinematic.hint.etching",
                    "etched_plus.cinematic.hint.album","etched_plus.cinematic.url","etched_plus.cinematic.title"))
                assert lang.has(key) && !lang.get(key).getAsString().isBlank() : locale+" "+key;
            assert !lang.has("etched_plus.configuration.cinematicInteractions");
        }
    }

    // Record volume option and its mixins (the bytecode itself is checked in transformCheck).
    private static void volume() throws Exception {
        assert Config.RECORD_VOLUME.getDefault()==1.5;
        assert Config.RECORD_VOLUME.getPath().equals(List.of("audio","recordVolumeMultiplier"));
        var mixins=JsonParser.parseString(Files.readString(Path.of("src/main/resources/etched_plus.mixins.json"))).getAsJsonObject()
                .getAsJsonArray("client").asList().stream().map(e->e.getAsString()).toList();
        assert mixins.contains("SoundEngineMixin") && mixins.contains("ChannelMixin");
        // Which sounds get the boost: RECORDS except note blocks. Placement in SoundEngine is checked in transformCheck.
        assert RecordGain.boosted(SoundSource.RECORDS,new ResourceLocation("minecraft:music_disc.13"));
        assert RecordGain.boosted(SoundSource.RECORDS,new ResourceLocation("etched:album_disc"));
        assert !RecordGain.boosted(SoundSource.RECORDS,new ResourceLocation("minecraft:block.note_block.harp"));
        assert !RecordGain.boosted(SoundSource.BLOCKS,new ResourceLocation("minecraft:music_disc.13"));
        assert !RecordGain.boosted(SoundSource.MASTER,new ResourceLocation("minecraft:ui.button.click"));
        // With no instance on this thread, or no loaded client config (as in this check), the gain is unchanged.
        assert RecordGain.scale(0.5f)==0.5f;
        RecordGain.push(null);
        assert RecordGain.scale(0.5f)==0.5f : "scaled without a loaded config";
        RecordGain.pop();
        // The stack is bounded and pop on an empty stack is harmless: a call that threw leaves its entry behind.
        for (int i=0;i<40;i++) RecordGain.push(null);
        for (int i=0;i<41;i++) RecordGain.pop();
        assert RecordGain.scale(0.5f)==0.5f : "entries left after the pops";
        for (String locale:List.of("zh_tw","zh_cn","en_us")) {
            var lang=JsonParser.parseString(Files.readString(ROOT.resolve("lang/"+locale+".json"))).getAsJsonObject();
            assert lang.has("etched_plus.configuration.recordVolumeMultiplier") : locale;
        }
    }

    // The scene classes link against the installed Cinematic jar, and every abstract base method has an
    // implementation. The same check must reject TopStation, which is abstract.
    private static void scenes() throws Exception {
        CinematicScenes.verify();
        try {
            CinematicScenes.requireImplemented(Class.forName("com.chenjin.etchedplus.compat.cinematic.TopStation"));
            assert false : "TopStation passed the implementation check";
        } catch (AbstractMethodError expected) {
            // Expected: restPoint and hint are left to the concrete scenes.
        }
    }
}
