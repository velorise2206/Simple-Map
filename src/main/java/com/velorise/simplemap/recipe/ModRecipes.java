//? if fabric {
package com.velorise.simplemap.recipe;

import com.velorise.simplemap.SimpleMap;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
//? if >=26.1 {
import net.minecraft.world.item.crafting.RecipeSerializer;
//?} else {
/*import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
*///?}

import java.util.function.Supplier;

public final class ModRecipes {
    //? if >=26.1 {
    private static final RecipeSerializer<CopyMapBookRecipe> COPY_RECIPE_INSTANCE = Registry.register(
            BuiltInRegistries.RECIPE_SERIALIZER,
            Identifier.fromNamespaceAndPath(SimpleMap.MODID, "copy_book_map"),
            new RecipeSerializer<>(CopyMapBookRecipe.CODEC, CopyMapBookRecipe.STREAM_CODEC));

    private static final RecipeSerializer<MergeMapBooksRecipe> MERGE_RECIPE_INSTANCE = Registry.register(
            BuiltInRegistries.RECIPE_SERIALIZER,
            Identifier.fromNamespaceAndPath(SimpleMap.MODID, "merge_book_maps"),
            new RecipeSerializer<>(MergeMapBooksRecipe.CODEC, MergeMapBooksRecipe.STREAM_CODEC));

    public static final Supplier<RecipeSerializer<CopyMapBookRecipe>> COPY_RECIPE = () -> COPY_RECIPE_INSTANCE;
    public static final Supplier<RecipeSerializer<MergeMapBooksRecipe>> MERGE_RECIPE = () -> MERGE_RECIPE_INSTANCE;
    //?} elif >=1.21.11 {
    /*private static final CustomRecipe.Serializer<CopyMapBookRecipe> COPY_RECIPE_INSTANCE = Registry.register(
            BuiltInRegistries.RECIPE_SERIALIZER,
            Identifier.fromNamespaceAndPath(SimpleMap.MODID, "copy_book_map"),
            new CustomRecipe.Serializer<>(CopyMapBookRecipe::new));

    private static final CustomRecipe.Serializer<MergeMapBooksRecipe> MERGE_RECIPE_INSTANCE = Registry.register(
            BuiltInRegistries.RECIPE_SERIALIZER,
            Identifier.fromNamespaceAndPath(SimpleMap.MODID, "merge_book_maps"),
            new CustomRecipe.Serializer<>(MergeMapBooksRecipe::new));

    public static final Supplier<RecipeSerializer<CopyMapBookRecipe>> COPY_RECIPE = () -> COPY_RECIPE_INSTANCE;
    public static final Supplier<RecipeSerializer<MergeMapBooksRecipe>> MERGE_RECIPE = () -> MERGE_RECIPE_INSTANCE;
    *///?} else {
    /*private static final net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer<CopyMapBookRecipe> COPY_RECIPE_INSTANCE = Registry.register(
            BuiltInRegistries.RECIPE_SERIALIZER,
            Identifier.fromNamespaceAndPath(SimpleMap.MODID, "copy_book_map"),
            new net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer<>(CopyMapBookRecipe::new));

    private static final net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer<MergeMapBooksRecipe> MERGE_RECIPE_INSTANCE = Registry.register(
            BuiltInRegistries.RECIPE_SERIALIZER,
            Identifier.fromNamespaceAndPath(SimpleMap.MODID, "merge_book_maps"),
            new net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer<>(MergeMapBooksRecipe::new));

    public static final Supplier<RecipeSerializer<CopyMapBookRecipe>> COPY_RECIPE = () -> COPY_RECIPE_INSTANCE;
    public static final Supplier<RecipeSerializer<MergeMapBooksRecipe>> MERGE_RECIPE = () -> MERGE_RECIPE_INSTANCE;
    *///?}

    private ModRecipes() {
    }

    public static void register() {
        // Static fields register recipe serializers into BuiltInRegistries.RECIPE_SERIALIZER.
    }
}
//?} elif neoforge {
/*
package com.velorise.simplemap.recipe;

import com.velorise.simplemap.SimpleMap;
import net.minecraft.core.registries.BuiltInRegistries;
//? if >=26.1 {
import net.minecraft.world.item.crafting.RecipeSerializer;
//?} else {
//import net.minecraft.world.item.crafting.CustomRecipe;
//import net.minecraft.world.item.crafting.RecipeSerializer;
//?}
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public class ModRecipes {
    public static final DeferredRegister<RecipeSerializer<?>> SERIALIZERS = DeferredRegister.create(BuiltInRegistries.RECIPE_SERIALIZER, SimpleMap.MODID);

    //? if >=26.1 {
    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<CopyMapBookRecipe>> COPY_RECIPE = SERIALIZERS.register("copy_book_map",
            () -> new RecipeSerializer<>(CopyMapBookRecipe.CODEC, CopyMapBookRecipe.STREAM_CODEC));

    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<MergeMapBooksRecipe>> MERGE_RECIPE = SERIALIZERS.register("merge_book_maps",
            () -> new RecipeSerializer<>(MergeMapBooksRecipe.CODEC, MergeMapBooksRecipe.STREAM_CODEC));
    //?} elif >=1.21.11 {
    //public static final DeferredHolder<RecipeSerializer<?>, CustomRecipe.Serializer<CopyMapBookRecipe>> COPY_RECIPE = SERIALIZERS.register("copy_book_map",
    //        () -> new CustomRecipe.Serializer<>(CopyMapBookRecipe::new));
    //
    //public static final DeferredHolder<RecipeSerializer<?>, CustomRecipe.Serializer<MergeMapBooksRecipe>> MERGE_RECIPE = SERIALIZERS.register("merge_book_maps",
    //        () -> new CustomRecipe.Serializer<>(MergeMapBooksRecipe::new));
    //?} else {
    //public static final DeferredHolder<RecipeSerializer<?>, net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer<CopyMapBookRecipe>> COPY_RECIPE = SERIALIZERS.register("copy_book_map",
    //        () -> new net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer<>(CopyMapBookRecipe::new));
    //
    //public static final DeferredHolder<RecipeSerializer<?>, net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer<MergeMapBooksRecipe>> MERGE_RECIPE = SERIALIZERS.register("merge_book_maps",
    //        () -> new net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer<>(MergeMapBooksRecipe::new));
    //?}
}
*/
//?} else {
/*
package com.velorise.simplemap.recipe;

import com.velorise.simplemap.SimpleMap;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public class ModRecipes {
    public static final DeferredRegister<RecipeSerializer<?>> SERIALIZERS =
            DeferredRegister.create(ForgeRegistries.RECIPE_SERIALIZERS, SimpleMap.MODID);

    public static final RegistryObject<SimpleCraftingRecipeSerializer<CopyMapBookRecipe>> COPY_RECIPE =
            SERIALIZERS.register("copy_book_map", () -> new SimpleCraftingRecipeSerializer<>(CopyMapBookRecipe::new));

    public static final RegistryObject<SimpleCraftingRecipeSerializer<MergeMapBooksRecipe>> MERGE_RECIPE =
            SERIALIZERS.register("merge_book_maps", () -> new SimpleCraftingRecipeSerializer<>(MergeMapBooksRecipe::new));
}
*/
//?}
