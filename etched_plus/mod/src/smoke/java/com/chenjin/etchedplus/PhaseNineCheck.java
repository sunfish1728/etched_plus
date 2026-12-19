package com.chenjin.etchedplus;

import com.google.gson.*;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;

public final class PhaseNineCheck {
    public static void main(String[] args) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        mixing();
        materials();
        resources();
        System.out.println("Phase nine leather colours, crafting, vinyl chain, cooling and resources passed");
    }
    private static void mixing() {
        var leather=(DyeableLeatherItem)Items.LEATHER_BOOTS;
        for (var dyes:List.of(List.of(DyeColor.RED),List.of(DyeColor.RED,DyeColor.BLUE),
                List.of(DyeColor.BLACK,DyeColor.LIME,DyeColor.YELLOW),
                List.of(DyeColor.WHITE,DyeColor.LIGHT_BLUE,DyeColor.PURPLE,DyeColor.PURPLE))) {
            for (int base:new int[]{-1,0x123456,0xf48733}) {
                var mix=new DyeRecipe.Mix();
                var boots=new ItemStack(Items.LEATHER_BOOTS);
                if (base>=0) {
                    leather.setColor(boots,base);
                    mix.add(base);
                }
                dyes.forEach(mix::dye);
                var dyed=DyeableLeatherItem.dyeArmor(boots,dyes.stream().map(DyeItem::byColor).toList());
                assert mix.rgb()==leather.getColor(dyed):dyes;
            }
        }
        var grid=new TransientCraftingContainer(new AbstractContainerMenu(null,0) {
            public boolean stillValid(Player p) { return true; }
            public ItemStack quickMoveStack(Player p,int slot) { return ItemStack.EMPTY; }
        },3,3);
        var recipe=new DyeRecipe(new ShapelessRecipe(new ResourceLocation("etched_plus","test"),
                "",CraftingBookCategory.MISC,new ItemStack(Items.BRICK),NonNullList.of(Ingredient.EMPTY,
                Ingredient.of(Items.CLAY_BALL,Items.BRICK),Ingredient.of(Items.RED_DYE,Items.BLUE_DYE))));
        grid.setItem(0,new ItemStack(Items.RED_DYE));
        assert !recipe.matches(grid,null);
        for (int n=1;n<=8;n++) {
            grid.setItem(n,new ItemStack(Items.CLAY_BALL,20));
            var out=recipe.assemble(grid,RegistryAccess.EMPTY);
            assert out.getCount()==n && VinylData.read(out.getTag()).equals(VinylData.SAMPLE);
        }
        grid.setItem(1,VinylData.dyed(0x123456).stack(Items.BRICK,1));
        grid.setItem(2,new ItemStack(Items.BLUE_DYE));
        var dyed=recipe.assemble(grid,RegistryAccess.EMPTY);
        var mix=new DyeRecipe.Mix();
        mix.add(0x123456);
        mix.dye(DyeColor.RED);
        mix.dye(DyeColor.BLUE);
        assert dyed.getCount()==7 && VinylData.read(dyed.getTag()).color()==mix.rgb();
        grid.setItem(3,new ItemStack(Items.STONE));
        assert !recipe.matches(grid,null);
        for (int i=0;i<9;i++) grid.setItem(i,new ItemStack(i==8?Items.CLAY_BALL:Items.RED_DYE));
        assert recipe.assemble(grid,RegistryAccess.EMPTY).getCount()==1;
        grid.clearContent();
        grid.setItem(0,new ItemStack(Items.CLAY_BALL));
        assert !recipe.matches(grid,null);
        // rule 1: black dye mix is carbon black, not dyed
        var blackRecipe=new DyeRecipe(new ShapelessRecipe(new ResourceLocation("etched_plus","test_black"),
                "",CraftingBookCategory.MISC,new ItemStack(Items.BRICK),NonNullList.of(Ingredient.EMPTY,
                Ingredient.of(Items.CLAY_BALL,Items.BRICK),Ingredient.of(Items.BLACK_DYE))));
        grid.setItem(0,new ItemStack(Items.BLACK_DYE));
        grid.setItem(1,new ItemStack(Items.CLAY_BALL));
        var black=blackRecipe.assemble(grid,RegistryAccess.EMPTY);
        assert VinylData.read(black.getTag()).equals(VinylData.BLACK) && black.getTag().contains(VinylData.KEY);
        assert VinylData.dyed(0x1d1d21).equals(VinylData.BLACK) && VinylData.dyed(0x1d1d22).kind().equals("dyed");
        var display=new CompoundTag();
        display.putInt("color",0x1d1d21);
        var recolored=new CompoundTag();
        recolored.put("display",display);
        assert VinylData.body(recolored).equals(VinylData.BLACK);
        // rule 2: pellets and vinyl without a colour are white
        assert VinylData.pellet(new ItemStack(Items.BRICK)).equals(VinylData.dyed(0xf9fffe));
        var noColor=new CompoundTag();
        var kindOnly=new CompoundTag();
        kindOnly.putString("kind","dyed");
        noColor.put(VinylData.KEY,kindOnly);
        assert VinylData.read(noColor).equals(VinylData.dyed(0xf9fffe)) && VinylData.pellet(new ItemStack(Items.BRICK)).color()==0xf9fffe;
        // rule 4: a re-dyed clear disc is dyed and the key follows on the next copy
        var clearDisc=VinylData.CLEAR.stack(Items.PAPER,1);
        clearDisc.getOrCreateTagElement("display").putInt("color",0x336699);
        assert VinylData.body(clearDisc.getTag()).equals(VinylData.dyed(0x336699));
        assert VinylData.read(VinylData.make(Items.BRICK,clearDisc).getTag()).equals(VinylData.dyed(0x336699));
    }
    private static void materials() {
        var recycle=new VinylCooking.Recycle(new BlastingRecipe(new ResourceLocation("etched_plus","recycle"),
                "",CookingBookCategory.MISC,Ingredient.of(Items.MUSIC_DISC_13),new ItemStack(Items.BRICK),0,100));
        var old=new CompoundTag();
        var base=new CompoundTag();
        base.putString("base","black");
        old.put(VinylData.KEY,base);
        assert VinylData.copy(old).equals(VinylData.BLACK.encode());
        assert VinylData.body(old).color()==0x1d1d21;
        for (var data:List.of(VinylData.BLACK,VinylData.CLEAR,VinylData.dyed(0x13579b),VinylData.dyed(0xf9fffe))) {
            boolean dyed=data.kind().equals("dyed");
            var stack=data.stack(Items.CLAY_BALL,1);
            assert VinylData.read(stack.getTag()).equals(data);
            assert data.encode().contains("color")==dyed && ((ListTag)data.encode().get("layers")).isEmpty();
            int seconds=data.seconds(90,60);
            assert seconds==(data==VinylData.BLACK?90:60);
            assert data.seconds(120,30)==(data==VinylData.BLACK?120:30);
            // rule 3: plain black never carries the key or any tag
            assert data!=VinylData.BLACK || !stack.hasTag();
            PressRules.start(stack.getOrCreateTag(),100);
            assert !PressRules.expired(stack.getTag(),99+seconds*20,seconds);
            assert PressRules.expired(stack.getTag(),100+seconds*20,seconds);
            for (int i=0;i<4;i++) stack=VinylData.make(Items.BRICK,stack);
            assert !stack.hasTag() || !stack.getTag().contains(PressRules.START);
            assert data!=VinylData.BLACK || !stack.hasTag();
            assert VinylData.body(stack.getTag()).equals(data);
            var blank=VinylData.blank(Items.PAPER,stack);
            assert (blank.getTagElement("display")!=null)==dyed;
            assert data!=VinylData.BLACK || !blank.hasTag();
            if (dyed) assert blank.getTagElement("display").getInt("color")==data.color();
            var result=new ItemStack(Items.MUSIC_DISC_13);
            var tag=result.getOrCreateTag();
            tag.putInt("DiscColor",0x515151);
            var labels=new CompoundTag();
            labels.putInt("Primary",0xff00ff);
            labels.putInt("Secondary",0x00ff00);
            tag.put("LabelColor",labels.copy());
            VinylData.etch(blank,result);
            assert tag.getCompound("LabelColor").equals(labels);
            int color=data==VinylData.BLACK?0x515151:data.color();
            assert tag.getInt("DiscColor")==color;
            assert tag.contains(VinylData.KEY)==(data!=VinylData.BLACK);
            assert VinylData.animation(tag,color)==(data==VinylData.CLEAR?color|0xa0000000:color);
            assert VinylData.body(tag).equals(data);
            tag.putString("Music","discard");
            tag.putLong(PressRules.START,10);
            for (var input:List.of(stack,blank,result)) {
                var hot=recycle.assemble(new net.minecraft.world.SimpleContainer(input),RegistryAccess.EMPTY);
                assert hot.is(Items.BRICK) && hot.getCount()==1;
                if (data==VinylData.BLACK) assert !hot.hasTag();
                else assert hot.getTag().size()==1 && hot.getTag().getCompound(VinylData.KEY).equals(data.encode());
            }
        }
        var external=new CompoundTag();
        external.putInt("DiscColor",0xabcdef);
        external.putInt("SecondaryColor",0xffffff);
        assert VinylData.body(external).equals(VinylData.dyed(0xabcdef));
    }
    private static JsonObject json(String path) throws Exception {
        return JsonParser.parseString(Files.readString(Path.of("src/main/resources/"+path+".json"))).getAsJsonObject();
    }
    private static void resources() throws Exception {
        String root="data/etched_plus/",assets="assets/etched_plus/";
        for (var entry:Map.of("resin_pellets","minecraft:crafting_shapeless","dyed_vinyl_pellets","etched_plus:dye_vinyl",
                "heat_resin_pellets","etched_plus:smelting","heat_dyed_vinyl_pellets","etched_plus:smelting").entrySet()) {
            var id=entry.getKey();
            var recipe=json(root+"recipes/"+id);
            if (id.equals("heat_dyed_vinyl_pellets")) assert !recipe.getAsJsonObject("result").has("nbt");
            assert recipe.get("type").getAsString().equals(entry.getValue());
            assert json(root+"advancements/recipes/"+id).getAsJsonObject("rewards")
                    .getAsJsonArray("recipes").get(0).getAsString().equals("etched_plus:"+id);
            var result=recipe.getAsJsonObject("result");
            if (id.startsWith("heat_")) {
                assert recipe.getAsJsonObject("ingredient").get("item").getAsString().equals("etched_plus:"+id.substring(5));
                assert result.get("item").getAsString().equals("etched_plus:hot_vinyl_puck");
            } else if (id.startsWith("resin")) assert result.get("count").getAsInt()==4;
            else assert recipe.getAsJsonArray("ingredients").get(1).getAsJsonObject().get("tag").getAsString().equals("forge:dyes");
        }
        var names=new ArrayList<>(List.of("resin_pellets","dyed_vinyl_pellets","clear_blank_music_disc"));
        for (var name:List.of("hot_vinyl_puck","cold_vinyl_puck","rough_vinyl_disc")) {
            var overrides=json(assets+"models/item/"+name).getAsJsonArray("overrides");
            assert overrides.size()==2;
            for (int i=0;i<2;i++) {
                var override=overrides.get(i).getAsJsonObject();
                assert override.getAsJsonObject("predicate").get("etched_plus:vinyl_kind").getAsFloat()==(i+1)*.5f;
                names.add(override.get("model").getAsString().substring("etched_plus:item/".length()));
            }
        }
        for (String pattern:List.of("flat","cross","eye","parallel","star","gold"))
            names.add("clear_"+pattern+"_etched_music_disc");
        try (var jar=new ZipFile("libs/etched-3.0.4.jar")) {
            for (var name:names) {
                var model=json(assets+"models/item/"+name);
                if (name.startsWith("clear_") || name.startsWith("resin"))
                    assert model.get("render_type").getAsString().equals("minecraft:translucent");
                var textures=model.getAsJsonObject("textures");
                if (name.contains("hot_")) assert textures.get("layer1").getAsString().endsWith("hot_vinyl_puck_overlay");
                for (var layer:textures.entrySet()) {
                    String file="assets/"+layer.getValue().getAsString().replace(":","/textures/")+".png";
                    assert file.startsWith("assets/etched/")?jar.getEntry(file)!=null:Files.isRegularFile(Path.of("src/main/resources/"+file)):file;
                }
            }
        }
        for (String lang:List.of("en_us","zh_tw","zh_cn")) {
            var dict=json(assets+"lang/"+lang);
            for (var key:List.of("item.etched_plus.resin_pellets","item.etched_plus.dyed_vinyl_pellets",
                    "vinyl.etched_plus.black","vinyl.etched_plus.clear","vinyl.etched_plus.dyed","jei.etched_plus.dyed_vinyl_pellets"))
                assert !dict.get(key).getAsString().isBlank();
        }
    }
}
