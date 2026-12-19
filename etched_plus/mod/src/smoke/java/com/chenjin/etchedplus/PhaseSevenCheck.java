package com.chenjin.etchedplus;

import com.google.gson.*;
import net.minecraft.nbt.*;
import net.minecraft.core.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.*;
import net.minecraftforge.items.wrapper.SidedInvWrapper;
import java.nio.file.*;
import javax.imageio.ImageIO;
import java.util.*;
import static com.chenjin.etchedplus.PressRules.*;

public final class PhaseSevenCheck {
    private static final Path ROOT=Path.of("src/main/resources");
    private static final String ASSETS="assets/etched_plus/";
    private static final String DATA="data/etched_plus/";
    private static final List<String> ITEMS=List.of("vinyl_pellets","hot_vinyl_puck","cold_vinyl_puck","rough_vinyl_disc");

    public static void main(String[] args) throws Exception {
        heat();
        press();
        vinyl();
        resources();
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        jeiRecipes();
        pelletDisplay();
        extraction();
        trim();
        persistence();
        System.out.println("Phase seven cooling, press, material history, recipes and assets passed");
    }
    private static void pelletDisplay() {
        var output=new ItemStack(Items.BRICK,2);
        output.getOrCreateTag().put(VinylData.KEY,VinylData.copy(null));
        var recipe=new ShapelessRecipe(new ResourceLocation("etched_plus","vinyl_pellets"),"",
                CraftingBookCategory.MISC,output,NonNullList.of(Ingredient.EMPTY,Ingredient.of(Items.COAL)));
        var display=new com.chenjin.etchedplus.compat.EtchedPlusJei.PelletDisplay(recipe);
        assert display.getRegistryName().equals(recipe.getId());
        var shown=new ArrayList<ItemStack>();
        var grid=mezz.jei.api.gui.ingredient.ICraftingGridHelper.class;
        var layout=mezz.jei.api.gui.builder.IRecipeLayoutBuilder.class;
        var proxy=java.lang.reflect.Proxy.newProxyInstance(grid.getClassLoader(),new Class<?>[]{grid,layout},
                (obj,method,args)->{
                    if (method.getName().equals("createAndSetOutputs"))
                        shown.add((ItemStack)((List<?>)args[1]).get(0));
                    return null;
                });
        display.setRecipe(layout.cast(proxy),grid.cast(proxy),null);
        assert shown.size()==1 && shown.get(0).getCount()==2 && !shown.get(0).hasTag();
        for (var real:List.of(recipe.getResultItem(RegistryAccess.EMPTY),recipe.assemble(null,RegistryAccess.EMPTY)))
            assert real.getCount()==2 && real.getTag().contains(VinylData.KEY);
    }

    private static void jeiRecipes() throws Exception {
        // Substitute registered vanilla items for the display stacks in this offline JVM.
        var ingredient=Ingredient.of(Items.COAL);
        var inputs=NonNullList.of(Ingredient.EMPTY,ingredient,Ingredient.of(Items.SHEARS));
        var result=new ItemStack(Items.BRICK);
        try (var paths=Files.walk(ROOT.resolve(DATA+"recipes"))) {
            for (var file:paths.filter(p->p.toString().endsWith(".json")).toList()) {
                var data=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                var id=new ResourceLocation("etched_plus",file.getFileName().toString().replace(".json",""));
                Recipe<?> recipe=switch(data.get("type").getAsString()) {
                    case "minecraft:crafting_shaped" -> new ShapedRecipe(id,"",CraftingBookCategory.MISC,2,1,inputs,result);
                    case "minecraft:crafting_shapeless" -> new ShapelessRecipe(id,"",CraftingBookCategory.MISC,result,inputs);
                    case "etched_plus:dye_vinyl" -> new DyeRecipe(new ShapelessRecipe(id,"",CraftingBookCategory.MISC,result,inputs));
                    case "etched_plus:trim" -> new TrimRecipe(new ShapelessRecipe(id,"",CraftingBookCategory.MISC,result,inputs));
                    case "etched_plus:smelting" -> new VinylCooking.Heat(new SmeltingRecipe(id,"",CookingBookCategory.MISC,ingredient,result,0,100));
                    case "etched_plus:blasting" -> new VinylCooking.Recycle(new BlastingRecipe(id,"",CookingBookCategory.MISC,ingredient,result,0,100));
                    default -> throw new AssertionError("Unmapped JEI recipe "+file);
                };
                assert !recipe.isSpecial() && !recipe.getIngredients().isEmpty():file;
                assert recipe.getType()==(recipe instanceof SmeltingRecipe ? RecipeType.SMELTING :
                        recipe instanceof BlastingRecipe ? RecipeType.BLASTING : RecipeType.CRAFTING):file;
                var output=recipe.getResultItem(RegistryAccess.EMPTY);
                assert !output.isEmpty() && !output.hasTag():file;
            }
        }
    }

    private static void extraction() {
        // Stand in for the registered hot item and the mixin's server clock.
        var furnace=new FurnaceBlockEntity(BlockPos.ZERO,Blocks.FURNACE.defaultBlockState()) {
            @Override public ItemStack removeItem(int slot,int count) {
                var result=super.removeItem(slot,count);
                HotPuck.extracted(slot,result,5000,Items.BRICK);
                return result;
            }
            @Override public ItemStack removeItemNoUpdate(int slot) {
                var result=super.removeItemNoUpdate(slot);
                HotPuck.extracted(slot,result,6000,Items.BRICK);
                return result;
            }
        };
        var puck=new ItemStack(Items.BRICK);
        puck.getOrCreateTag().put(VinylData.KEY,VinylData.copy(null));
        puck.getTag().getCompound(VinylData.KEY).putString("kind","clear");
        HotPuck.extracted(0,puck,4000,Items.BRICK);
        HotPuck.extracted(1,puck,4000,Items.BRICK);
        var other=new ItemStack(Items.STONE);
        HotPuck.extracted(2,other,4000,Items.BRICK);
        assert !other.hasTag() && !puck.getTag().contains(START);
        furnace.setItem(2,puck);
        var handler=new SidedInvWrapper(furnace,Direction.DOWN);
        var preview=handler.extractItem(0,1,true);
        assert preview.is(Items.BRICK) && !preview.getTag().contains(START);
        assert furnace.getItem(2)==puck && !puck.getTag().contains(START);
        var taken=handler.extractItem(0,1,false);
        assert furnace.getItem(2).isEmpty() && taken.getTag().getLong(START)==5000;
        assert taken.getTag().getCompound(VinylData.KEY).getString("kind").equals("clear");
        assert expired(taken.getTag(),6200,60);
        HotPuck.extracted(2,taken,6200,Items.BRICK);
        assert taken.getTag().getLong(START)==5000;
        furnace.setItem(2,new ItemStack(Items.BRICK));
        var plain=new net.minecraftforge.items.wrapper.InvWrapper(furnace);
        assert !plain.extractItem(2,1,true).hasTag() && !furnace.getItem(2).hasTag();
        assert plain.extractItem(2,1,false).getTag().getLong(START)==5000;
        furnace.setItem(2,new ItemStack(Items.BRICK));
        assert furnace.removeItemNoUpdate(2).getTag().getLong(START)==6000;
    }
    private static void trim() {
        var grid=new TransientCraftingContainer(new AbstractContainerMenu(null,0) {
            public boolean stillValid(Player player) { return true; }
            public ItemStack quickMoveStack(Player player,int index) { return ItemStack.EMPTY; }
        },1,1);
        var blank=new ItemStack(Items.MUSIC_DISC_13);
        var recipe=new TrimRecipe(new ShapelessRecipe(new ResourceLocation("etched_plus","trim"),
                "",CraftingBookCategory.MISC,blank,NonNullList.create()),blank);
        var tool=new ItemStack(Items.SHEARS);
        tool.setDamageValue(7);
        tool.getOrCreateTag().putString("marker","keep");
        // Only the tool slot is needed. Forge's extra item tags require the game loader.
        grid.setItem(0,tool);
        var remaining=recipe.getRemainingItems(grid);
        var expected=tool.getTag().copy();
        expected.putInt("Damage",8);
        assert remaining.get(0).is(Items.SHEARS) && remaining.get(0).getCount()==1;
        assert remaining.get(0).getTag().equals(expected) && tool.getDamageValue()==7;
        tool.setDamageValue(tool.getMaxDamage()-1);
        assert recipe.getRemainingItems(grid).get(0).isEmpty();
    }
    private static void persistence() {
        var block=Blocks.FURNACE.defaultBlockState();
        var press=new PressEntity(BlockEntityType.FURNACE,BlockPos.ZERO,block);
        var puck=new ItemStack(Items.BRICK);
        puck.getOrCreateTag().putLong(START,123);
        puck.getTag().put(VinylData.KEY,VinylData.copy(null));
        var input=new CompoundTag();
        input.put("Content",puck.save(new CompoundTag()));
        input.putString("State","PRESSING");
        input.putInt("Pumps",4);
        input.putLong("Started",1L<<34);
        press.load(input);
        var saved=press.saveWithoutMetadata();
        assert saved.equals(input);
        var restored=new PressEntity(BlockEntityType.FURNACE,BlockPos.ZERO,block);
        restored.load(saved);
        assert ItemStack.matches(restored.display(),puck) && restored.saveWithoutMetadata().equals(input);
    }
    private static void heat() {
        CompoundTag tag=new CompoundTag();
        assert duration(9)==200 && duration(60)==1200 && duration(601)==12000;
        assert left(tag,100000,60)==1200 && tag.isEmpty();
        assert start(tag,5000) && !start(tag,6000);
        assert left(tag,4999,60)==1200 && left(tag,6000,60)==200;
        assert seconds(left(tag,6199,60))==1;
        assert !expired(tag,6199,60) && expired(tag,6200,60);
        assert left(tag,6200,60)==0 && left(tag,10000000,60)==0;
        assert width(1200,60)==13 && width(1,60)==1 && width(0,60)==0;
        assert color(1200,60)==0xff910a && color(0,60)==0x640c0a;
        var invalid=new CompoundTag();
        for (long value:new long[]{Long.MIN_VALUE,-1,5001,Long.MAX_VALUE}) {
            invalid.putLong(START,value);
            assert left(invalid,5000,60)==1200 && invalid.getLong(START)==value;
            assert start(invalid,5000) && invalid.getLong(START)==5000;
            assert !start(invalid,5001) && left(invalid,5001,60)==1199 && expired(invalid,6200,60);
        }
        invalid.putLong(START,0);
        assert expired(invalid,Long.MAX_VALUE,60);
        invalid.putLong(START,Long.MAX_VALUE-1);
        assert left(invalid,Long.MAX_VALUE,60)==1199;
        int last=13;
        for (int i=0;i<1300;i++) {
            int ticks=left(tag,5000+i,60);
            assert ticks>=0 && seconds(ticks)>=0 && width(ticks,60)<=last;
            last=width(ticks,60);
        }
    }
    private static void press() {
        assert decide(State.EMPTY,Input.COLD,0,4,false,true)==Action.REFUSE;
        assert decide(State.EMPTY,Input.HOT,0,4,false,true)==Action.INSERT;
        for (State state:State.values()) {
            assert decide(state,Input.HOT,0,4,false,false)==Action.DISABLED;
            for (Input input:Input.values()) assert decide(state,input,4,4,false,false)==Action.DISABLED;
        }
        for (Input input:Input.values()) {
            assert decide(State.PRESSING,input,4,4,false,true)==Action.WAIT;
        }
        for (int n:List.of(1,4,20)) {
            for (int i=0;i<n;i++) {
                assert decide(State.LOADED,Input.OTHER,i,n,false,true)==(i==n-1?Action.START:Action.STEP);
                assert decide(State.LOADED,Input.OTHER,i,n,true,true)==Action.REFUSE;
                assert decide(State.LOADED,Input.HOT,i,n,false,true)==Action.WAIT;
            }
        }
        assert !done(300,349) && done(300,350) && done(300,900);
        assert decide(State.LOADED,Input.TAKE,3,4,true,true)==Action.TAKE;
        assert decide(State.FLASHED,Input.TAKE,4,4,false,true)==Action.TAKE;
        assert decide(State.FLASHED,Input.OTHER,4,4,false,true)==Action.HINT;
        Action trim=decide(State.FLASHED,Input.SHEARS,4,4,false,true);
        assert trim==Action.TRIM && toolCost(trim)==1 && output(State.FLASHED,trim)==Product.BLANK;
        assert output(State.EMPTY,Action.TAKE)==Product.NONE;
        assert output(State.LOADED,Action.TAKE)==Product.PUCK;
        assert output(State.PRESSING,Action.TAKE)==Product.PUCK;
        assert output(State.FLASHED,Action.TAKE)==Product.ROUGH;
        assert keepRecipe("etched:blank_music_disc",true) && !keepRecipe("etched:blank_music_disc",false);
        assert keepRecipe("etched_plus:recycle",false);
    }
    private static void vinyl() {
        var pellets=new CompoundTag();
        var defaults=VinylData.copy(null);
        assert defaults.getString("kind").equals("black") && defaults.contains("layers",Tag.TAG_LIST);
        var layer=new CompoundTag();
        layer.putString("pattern","test");
        layer.putString("color","black");
        ((ListTag)defaults.get("layers")).add(layer);
        pellets.put(VinylData.KEY,defaults);
        var input=pellets;
        for (String stage:List.of("hot","cold","reheated","rough","blank")) {
            var result=new CompoundTag();
            result.put(VinylData.KEY,VinylData.copy(input));
            assert result.equals(pellets):stage;
            assert result.get(VinylData.KEY)!=input.get(VinylData.KEY);
            input=result;
        }
        layer.putString("color","changed");
        assert !input.equals(pellets);
    }
    private static JsonObject json(String path) throws Exception {
        return JsonParser.parseString(Files.readString(ROOT.resolve(path+".json"))).getAsJsonObject();
    }
    private static void model(String path) throws Exception {
        var model=json(ASSETS+"models/"+path);
        var textures=model.getAsJsonObject("textures");
        for (var e:textures.entrySet()) {
            String ref=e.getValue().getAsString();
            assert ref.startsWith("etched_plus:");
            var png=ROOT.resolve(ASSETS+"textures/"+ref.substring(12)+".png");
            var image=ImageIO.read(png.toFile());
            assert image.getWidth()==16 && image.getHeight()==16:png;
        }
        if (model.has("elements")) for (var box:model.getAsJsonArray("elements")) {
            var faces=box.getAsJsonObject().getAsJsonObject("faces");
            assert faces.size()==6;
            for (var e:faces.entrySet())
                assert textures.has(e.getValue().getAsJsonObject().get("texture").getAsString().substring(1));
        }
    }
    private static void resources() throws Exception {
        var types=Map.of("vinyl_pellets","minecraft:crafting_shapeless","record_press","minecraft:crafting_shaped",
                "hot_vinyl_puck","etched_plus:smelting","reheat","etched_plus:smelting",
                "recycle","etched_plus:blasting","trim","etched_plus:trim");
        for (var e:types.entrySet()) {
            var recipe=json(DATA+"recipes/"+e.getKey());
            assert recipe.get("type").getAsString().equals(e.getValue());
            assert json(DATA+"advancements/recipes/"+e.getKey()).has("rewards");
            if (recipe.has("cookingtime")) {
                assert recipe.get("cookingtime").getAsInt()==(e.getKey().equals("hot_vinyl_puck")?200:100);
                assert recipe.get("result").getAsString().equals("etched_plus:hot_vinyl_puck");
            }
        }
        assert json(DATA+"recipes/recycle").getAsJsonArray("ingredient").size()==3;
        var pellets=json(DATA+"recipes/vinyl_pellets").getAsJsonObject("result");
        assert pellets.get("count").getAsInt()==2;
        assert pellets.getAsJsonObject("nbt").getAsJsonObject(VinylData.KEY).get("kind").getAsString().equals("black");
        assert json(DATA+"loot_tables/blocks/record_press").has("pools");
        assert json("data/minecraft/tags/blocks/mineable/pickaxe").has("values");
        for (String item:ITEMS) model("item/"+item);
        for (String part:List.of("item/record_press","block/record_press","block/record_press_platen","block/record_press_lever"))
            model(part);
        var variants=json(ASSETS+"blockstates/record_press").getAsJsonObject("variants");
        int y=0;
        for (String dir:List.of("north","east","south","west")) {
            var variant=variants.getAsJsonObject("facing="+dir);
            assert variant.get("model").getAsString().equals("etched_plus:block/record_press");
            assert (!variant.has("y")?0:variant.get("y").getAsInt())==y;
            y+=90;
        }
        var sounds=json(ASSETS+"sounds");
        for (String id:List.of("step","slam","hiss","trim")) assert sounds.has("press."+id);
        for (String lang:List.of("zh_tw","zh_cn","en_us")) {
            var translations=json(ASSETS+"lang/"+lang);
            for (String item:ITEMS) assert translations.has("item.etched_plus."+item);
            for (String key:List.of("block.etched_plus.record_press","press.etched_plus.refuse","press.etched_plus.hint",
                    "press.etched_plus.disabled","press.etched_plus.heat","jei.etched_plus.hot_vinyl_puck",
                    "jei.etched_plus.rough_vinyl_disc","jei.etched_plus.record_press"))
                assert !translations.get(key).getAsString().isBlank():key;
        }
    }
}
