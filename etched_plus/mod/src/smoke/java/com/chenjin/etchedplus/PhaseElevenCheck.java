package com.chenjin.etchedplus;

import com.google.gson.JsonParser;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.imageio.ImageIO;
import net.minecraft.nbt.CompoundTag;

public final class PhaseElevenCheck {
    private static final Path ROOT=Path.of("src/main/resources/assets/etched_plus");

    public static void main(String[] args) throws Exception {
        var tag=new CompoundTag();
        PressRules.start(tag,100);
        for (int seconds:new int[]{10,60,90,600}) {
            int total=20*seconds;
            for (int i=0;i<=total+1;i++) {
                int light=PressRules.light(PressRules.left(tag,100+i,seconds),seconds);
                assert light==Math.max(0,9-i*9/total) : i;
            }
        }
        Path classes=Path.of(PressRules.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        int scanned=0;
        try (var files=Files.walk(classes)) {
            for (Path file:files.filter(p->p.toString().endsWith(".class")).toList()) {
                String name=classes.relativize(file).toString().replace('\\','/');
                if (name.contains("/compat/")) continue;
                String bytes=Files.readString(file,StandardCharsets.ISO_8859_1).replace('.','/');
                for (String prefix:List.of("dev/lambdaurora/lambdynlights/","toni/sodiumdynamiclights/",
                        "org/com/dynamiclantern/","org/tastytrash/spatialGUI/","net/irisshaders/",
                        "net/caffeinemc/","org/embeddedt/embeddium/","me/jellysquid/mods/sodium/",
                        "einstein/subtle_effects/","mod/chloeprime/aaaparticles/"))
                    assert !bytes.contains(prefix) : name+" "+prefix;
                scanned++;
            }
        }
        assert scanned>50;
        for (String locale:List.of("zh_tw","zh_cn","en_us")) {
            var lang=JsonParser.parseString(Files.readString(ROOT.resolve("lang/"+locale+".json"))).getAsJsonObject();
            for (String key:List.of("dynamicLights","fancyParticles"))
                assert !lang.get("etched_plus.configuration."+key).getAsString().isBlank();
        }
        for (String name:("cold_vinyl_puck hot_vinyl_puck hot_vinyl_puck_overlay clear_vinyl_puck "
                +"vinyl_puck_tint rough_vinyl_disc rough_vinyl_disc_tint clear_rough_vinyl_disc "
                +"clear_blank_music_disc clear_etched_music_disc").split(" ")) check("item/"+name,16);
        for (String name:List.of("block/press_die","block/press_plate","../../etched/textures/item/blank_music_disc",
                "../../etched/textures/item/etched_music_disc")) check(name,16);
        check("etching/disc_top",32);
        var item=ROOT.resolve("textures/item");
        var mask=ImageIO.read(item.resolve("hot_vinyl_puck_overlay.png").toFile());
        for (String texture:List.of("hot_vinyl_puck","hot_vinyl_puck_overlay")) {
            var spec=ImageIO.read(item.resolve(texture+"_s.png").toFile());
            for (int y=0;y<16;y++) for (int x=0;x<16;x++) {
                int alpha=spec.getRGB(x,y)>>>24;
                assert (alpha>0 && alpha<255)==((mask.getRGB(x,y)>>>24)>0) : texture;
            }
        }
        System.out.println("Phase eleven light curve, "+scanned+" classes, translations and emission passed");
        for (String shape:List.of("puck","rough","blank","etched","top"))
            for (String pattern:List.of("gradient","marble","rings","splatter","split","stars","sunburst","swirl"))
                for (String variant:List.of("","_clear"))
                    check("shaded/"+shape+"/"+pattern+variant,shape.equals("top")?32:16);
    }
    private static void check(String name,int size) throws Exception {
        for (String suffix:List.of("_s","_n")) {
            var path=ROOT.resolve("textures/"+name+suffix+".png");
            var image=ImageIO.read(path.toFile());
            assert image.getWidth()==size && image.getHeight()==size && image.getColorModel().hasAlpha() : path;
        }
    }
}
