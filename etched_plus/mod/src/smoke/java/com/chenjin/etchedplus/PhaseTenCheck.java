package com.chenjin.etchedplus;

import com.google.gson.*;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;
import static com.chenjin.etchedplus.PressRules.*;
import static com.chenjin.etchedplus.VinylPattern.*;

public final class PhaseTenCheck {
    private static final Path ROOT=Path.of("src/main/resources");
    private static final String ART="assets/etched_plus/",DATA="data/etched_plus/";
    private static JsonObject json(String file) throws Exception {
        return JsonParser.parseString(Files.readString(ROOT.resolve(file+".json"))).getAsJsonObject();
    }
    public static void main(String[] args) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var white=new VinylData.Layer(SPLIT,0xffffff,false);
        var black=VinylData.BLACK;
        var patterned=black.with(List.of(white));
        assert patterned.seconds(90,60)==90;
        assert black.stack(Items.BRICK,1).getTag()==null;
        var puck=patterned.stack(Items.BRICK,1);
        assert puck.getTag().contains(VinylData.KEY);
        assert VinylData.read(puck.getTag()).equals(patterned);
        var copy=VinylData.copy(puck.getTag());
        assert copy.equals(patterned.encode());
        copy.remove("layers");
        assert VinylData.read(puck.getTag()).equals(patterned);
        var blank=VinylData.blank(Items.PAPER,VinylData.make(Items.STONE,puck));
        blank.getOrCreateTagElement("display").putInt("color",0x123456);
        var result=new ItemStack(Items.MUSIC_DISC_13);
        VinylData.etch(blank,result);
        assert VinylData.read(result.getTag()).equals(VinylData.dyed(0x123456).with(List.of(white)));
        assert result.getTag().getInt("DiscColor")==0x123456;
        assert black.with(Collections.nCopies(7,white)).layers().size()==6;
        assert patterned.recycle().equals(VinylData.dyed(0x868688));
        assert black.with(List.of(white,white)).recycle().equals(patterned.recycle());
        var dark=paint(null,SPLIT,black);
        assert black.with(List.of(white,dark)).recycle().equals(black);
        var clear=paint(null,SWIRL,VinylData.CLEAR);
        assert VinylData.CLEAR.with(List.of(clear)).recycle().equals(VinylData.CLEAR);
        assert black.with(List.of(clear)).recycle().kind().equals("dyed");
        for (var material:List.of(MARBLE,SPLATTER,SWIRL)) {
            assert paint(null,material,black).pattern()==material;
            for (var p:values()) if (p.level>0) assert paint(p,material,black).pattern()==p;
        }
        for (int max=1;max<=6;max++) {
            assert addition(false,0,max-1,max)==Addition.ACCEPT;
            assert addition(false,0,max,max)==Addition.FULL;
            assert addition(true,0,0,max)==Addition.REFUSE;
            assert addition(false,1,0,max)==Addition.STARTED;
        }
        var press=new PressEntity(BlockEntityType.FURNACE,BlockPos.ZERO,Blocks.FURNACE.defaultBlockState());
        var tag=new CompoundTag();
        tag.putString("State","LOADED");
        tag.put("Content",puck.save(new CompoundTag()));
        tag.put("Template",new ItemStack(Items.IRON_INGOT).save(new CompoundTag()));
        press.load(tag);
        var added=List.of(new ItemStack(Items.BRICK),new ItemStack(Items.COAL),new ItemStack(Items.RED_DYE));
        start(added.get(0).getOrCreateTag(),1234);
        press.add(added.get(0),clear);
        press.add(added.get(1),dark);
        press.add(added.get(2),white);
        press.load(press.getUpdateTag());
        assert press.template().is(Items.IRON_INGOT) && ItemStack.matches(puck,press.display());
        var layers=press.painted().layers();
        assert layers.equals(List.of(white,clear,dark,white));
        var returns=press.drain();
        assert returns.size()==3 && press.drain().isEmpty() && press.painted().equals(patterned);
        for (int i=0;i<3;i++) assert ItemStack.matches(added.get(i),returns.get(i));
        var none=ItemStack.EMPTY;
        var tmpl=new ItemStack(Items.IRON_INGOT);
        assert PressEntity.takesTemplate(true,true,none,State.EMPTY,tmpl);
        assert !PressEntity.takesTemplate(false,true,none,State.EMPTY,tmpl);
        assert !PressEntity.takesTemplate(true,false,none,State.EMPTY,tmpl);
        assert !PressEntity.takesTemplate(true,true,none,State.EMPTY,none);
        assert !PressEntity.takesTemplate(true,true,puck,State.LOADED,tmpl);
        assert !PressEntity.takesTemplate(true,true,new ItemStack(Items.PAPER),State.FLASHED,tmpl);
        assert !PressEntity.takesTemplate(true,true,puck,State.PRESSING,tmpl);
        var held=new ItemStack(Items.IRON_INGOT,5);
        assert PressEntity.takeOne(held,true).getCount()==1 && held.getCount()==5;
        assert PressEntity.takeOne(held,false).getCount()==1 && held.getCount()==4;
        assert VinylData.KEY.equals("etched_plus:vinyl");
        var buf=new FriendlyByteBuf(Unpooled.buffer());
        var packet=new EtchNet.Start(new ResourceLocation("minecraft:overworld"),BlockPos.ZERO,1,20,1,2,3,"a","b",layers);
        packet.write(buf);
        assert new EtchNet.Start(buf).equals(packet) && !buf.isReadable();
        buf.release();
        resources();
        System.out.println("Phase ten layers, recycling, press, packet, trades, loot and resources passed");
    }
    private static void resources() throws Exception {
        assert TemplateLoot.BARD.equals("etched:bard");
        assert List.of(SPLIT,RINGS,SUNBURST,GRADIENT,STARS).stream().map(p->p.level).toList().equals(List.of(2,3,4,4,5));
        try (var zip=new ZipFile("libs/etched-3.0.4.jar")) {
            var clazz=zip.getEntry("gg/moonflower/etched/core/registry/EtchedVillagers.class");
            assert new String(zip.getInputStream(clazz).readAllBytes(),java.nio.charset.StandardCharsets.ISO_8859_1).contains(TemplateLoot.BARD);
            var disc=ImageIO.read(zip.getInputStream(zip.getEntry("assets/etched/textures/item/etched_music_disc.png")));
            for (var p:values()) for (String shape:List.of("puck","disc","top")) {
                var mask=ImageIO.read(ROOT.resolve(ART+"textures/vinyl_pattern/"+shape+"/"+p.id()+".png").toFile());
                assert mask.getWidth()==(shape.equals("top")?32:16) && mask.getHeight()==mask.getWidth();
                if (!shape.equals("disc")) continue;
                int pixel=0;
                for (int y=0;y<16;y++) for (int x=0;x<16;x++) {
                    int alpha=mask.getRGB(x,y)>>>24;
                    if ((disc.getRGB(x,y)>>>24)!=0) assert Math.round(p.coverage(pixel++)*255)==alpha;
                    else assert alpha==0;
                }
                assert pixel==108;
            }
        }
        assert json("assets/minecraft/atlases/blocks").getAsJsonArray("sources").size()>=2;
        var global=json("data/forge/loot_modifiers/global_loot_modifiers");
        assert !global.get("replace").getAsBoolean() && global.getAsJsonArray("entries").get(0).getAsString().equals("etched_plus:templates");
        var loot=json(DATA+"loot_modifiers/templates");
        assert loot.get("type").getAsString().equals("etched_plus:template");
        var conditions=loot.getAsJsonArray("conditions");
        assert conditions.get(1).getAsJsonObject().get("chance").getAsDouble()==.06;
        for (var condition:conditions) {
            var name=new ResourceLocation(condition.getAsJsonObject().get("condition").getAsString());
            assert net.minecraft.core.registries.BuiltInRegistries.LOOT_CONDITION_TYPE.containsKey(name):name;
        }
        assert conditions.get(0).getAsJsonObject().get("condition").getAsString().equals("minecraft:any_of");
        var tables=new HashSet<String>();
        for (var term:conditions.get(0).getAsJsonObject().getAsJsonArray("terms")) {
            assert term.getAsJsonObject().get("condition").getAsString().equals("forge:loot_table_id");
            assert tables.add(term.getAsJsonObject().get("loot_table_id").getAsString());
        }
        for (String table:tables)
            assert net.minecraft.world.level.storage.loot.BuiltInLootTables.all().contains(new ResourceLocation(table)):table;
        assert tables.containsAll(List.of("minecraft:chests/simple_dungeon","minecraft:chests/ancient_city",
                "minecraft:chests/village/village_plains_house")) && tables.size()==19;
        for (var p:values()) {
            String n=p.template(),item="etched_plus:"+n;
            for (var locale:List.of("en_us","zh_tw","zh_cn")) {
                var lang=json(ART+"lang/"+locale);
                assert lang.has(p.key());
                for (String key:List.of("jei.etched_plus.patterns","jei.etched_plus.template","press.etched_plus.full","press.etched_plus.started"))
                    assert lang.has(key);
                if (p.level>0) assert lang.has("item.etched_plus."+n);
            }
            if (p.level==0) continue;
            assert ImageIO.read(ROOT.resolve(ART+"textures/item/"+n+".png").toFile()).getWidth()==16;
            assert json(ART+"models/item/"+n).getAsJsonObject("textures").get("layer0").getAsString().equals("etched_plus:item/"+n);
            var recipe=json(DATA+"recipes/"+n);
            assert recipe.get("type").getAsString().equals("minecraft:crafting_shaped");
            assert recipe.getAsJsonArray("pattern").equals(new Gson().toJsonTree(List.of("III","ITI","IRI")));
            var key=recipe.getAsJsonObject("key");
            assert key.getAsJsonObject("T").get("item").getAsString().equals(item);
            assert key.getAsJsonObject("I").get("item").getAsString().equals("minecraft:iron_ingot");
            assert key.getAsJsonObject("R").get("item").getAsString().equals("etched_plus:resin_pellets");
            var output=recipe.getAsJsonObject("result");
            assert output.get("item").getAsString().equals(item) && output.get("count").getAsInt()==2;
            assert json(DATA+"advancements/recipes/"+n).getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString().equals(item);
        }
    }
}
