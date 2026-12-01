//? if fabric {
package com.velorise.simplemap;

import com.velorise.simplemap.item.EmptyMapBookItem;
import com.velorise.simplemap.item.MapBookItem;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
//? if >=1.21.11 {
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
//?} else {
/*import net.minecraft.resources.Identifier;
*///?}
import net.minecraft.world.item.Item;

import java.util.function.Supplier;

public final class ModItems {
    //? if >=1.21.11 {
    private static final ResourceKey<Item> EMPTY_MAP_BOOK_KEY = ResourceKey.create(
            Registries.ITEM, Identifier.fromNamespaceAndPath(SimpleMap.MODID, "empty_book_map"));
    private static final ResourceKey<Item> MAP_BOOK_KEY = ResourceKey.create(
            Registries.ITEM, Identifier.fromNamespaceAndPath(SimpleMap.MODID, "book_map"));

    private static final EmptyMapBookItem EMPTY_MAP_BOOK_INSTANCE = Registry.register(
            BuiltInRegistries.ITEM,
            EMPTY_MAP_BOOK_KEY,
            new EmptyMapBookItem(new Item.Properties().setId(EMPTY_MAP_BOOK_KEY).stacksTo(1)));

    private static final MapBookItem MAP_BOOK_INSTANCE = Registry.register(
            BuiltInRegistries.ITEM,
            MAP_BOOK_KEY,
            new MapBookItem(new Item.Properties().setId(MAP_BOOK_KEY).stacksTo(1)));
    //?} else {
    /*private static final EmptyMapBookItem EMPTY_MAP_BOOK_INSTANCE = Registry.register(
            BuiltInRegistries.ITEM,
            Identifier.fromNamespaceAndPath(SimpleMap.MODID, "empty_book_map"),
            new EmptyMapBookItem(new Item.Properties().stacksTo(1)));

    private static final MapBookItem MAP_BOOK_INSTANCE = Registry.register(
            BuiltInRegistries.ITEM,
            Identifier.fromNamespaceAndPath(SimpleMap.MODID, "book_map"),
            new MapBookItem(new Item.Properties().stacksTo(1)));
    *///?}

    public static final Supplier<EmptyMapBookItem> EMPTY_MAP_BOOK = () -> EMPTY_MAP_BOOK_INSTANCE;
    public static final Supplier<MapBookItem> MAP_BOOK = () -> MAP_BOOK_INSTANCE;

    private ModItems() {}

    public static void register() {}
}
//?} elif neoforge {
/*
package com.velorise.simplemap;

import com.velorise.simplemap.item.EmptyMapBookItem;
import com.velorise.simplemap.item.MapBookItem;
import net.minecraft.world.item.Item;
//? if >=1.21.11 {
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

public class ModItems {
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(SimpleMap.MODID);

    public static final DeferredItem<EmptyMapBookItem> EMPTY_MAP_BOOK = ITEMS.registerItem(
            "empty_book_map", props -> new EmptyMapBookItem(props.stacksTo(1)));

    public static final DeferredItem<MapBookItem> MAP_BOOK = ITEMS.registerItem(
            "book_map", props -> new MapBookItem(props.stacksTo(1)));
}
//?} else {
//import net.minecraft.core.registries.BuiltInRegistries;
//import net.neoforged.neoforge.registries.DeferredHolder;
//import net.neoforged.neoforge.registries.DeferredRegister;
//
//public class ModItems {
//    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(BuiltInRegistries.ITEM, SimpleMap.MODID);
//
//    public static final DeferredHolder<Item, EmptyMapBookItem> EMPTY_MAP_BOOK = ITEMS.register("empty_book_map",
//            () -> new EmptyMapBookItem(new Item.Properties().stacksTo(1)));
//
//    public static final DeferredHolder<Item, MapBookItem> MAP_BOOK = ITEMS.register("book_map",
//            () -> new MapBookItem(new Item.Properties().stacksTo(1)));
//}
//?}
*/
//?} else {
/*
package com.velorise.simplemap;

import com.velorise.simplemap.item.EmptyMapBookItem;
import com.velorise.simplemap.item.MapBookItem;
import net.minecraft.world.item.Item;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public class ModItems {
    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, SimpleMap.MODID);

    public static final RegistryObject<EmptyMapBookItem> EMPTY_MAP_BOOK = ITEMS.register("empty_book_map",
            () -> new EmptyMapBookItem(new Item.Properties().stacksTo(1)));

    public static final RegistryObject<MapBookItem> MAP_BOOK = ITEMS.register("book_map",
            () -> new MapBookItem(new Item.Properties().stacksTo(1)));
}
*/
//?}
