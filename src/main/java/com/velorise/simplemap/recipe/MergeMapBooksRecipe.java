package com.velorise.simplemap.recipe;

//? if >=26.1 {
import com.mojang.serialization.MapCodec;
//?} elif >=1.21.1 {
/*import net.minecraft.core.HolderLookup;
*///?} else {
/*import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.CraftingContainer;
*///?}
import com.velorise.simplemap.ModItems;
import com.velorise.simplemap.PlatformBridge;
//? if >=1.21.1
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
//? if >=26.1 {
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
//?} else {
/*import net.minecraft.world.item.crafting.CraftingBookCategory;
*///?}
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
//? if >=1.21.1 {
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.CraftingInput;
//?}
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

public class MergeMapBooksRecipe extends CustomRecipe {
    //? if >=26.1 {
    public static final MergeMapBooksRecipe INSTANCE = new MergeMapBooksRecipe();
    public static final MapCodec<MergeMapBooksRecipe> CODEC = MapCodec.unit(INSTANCE);
    public static final StreamCodec<RegistryFriendlyByteBuf, MergeMapBooksRecipe> STREAM_CODEC = StreamCodec.unit(INSTANCE);

    public MergeMapBooksRecipe() {
        super();
    }
    //?} elif >=1.21.1 {
    /*public MergeMapBooksRecipe(CraftingBookCategory category) {
        super(category);
    }
    *///?} else {
    /*public MergeMapBooksRecipe(ResourceLocation id, CraftingBookCategory category) {
        super(id, category);
    }
    *///?}

    //? if >=1.21.1 {
    @Override
    public boolean matches(CraftingInput input, Level level) {
        if (!PlatformBridge.areMapBooksReady()) return false;
        int bookWithDataCount = 0;

        for (int i = 0; i < input.size(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) continue;

            if (stack.is(ModItems.MAP_BOOK.get())) {
                CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
                CompoundTag tag = customData != null ? customData.copyTag() : null;
                if (tag != null && tag.contains("MapBookID")) {
                    bookWithDataCount++;
                } else {
                    return false;
                }
            } else {
                return false;
            }
        }

        return bookWithDataCount == 2;
    }
    //?} else {
    /*@Override
    public boolean matches(CraftingContainer input, Level level) {
        if (!PlatformBridge.areMapBooksReady()) return false;
        int bookWithDataCount = 0;

        for (int i = 0; i < input.getContainerSize(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) continue;

            if (stack.is(ModItems.MAP_BOOK.get())) {
                CompoundTag tag = stack.getTag();
                if (tag != null && tag.contains("MapBookID")) {
                    bookWithDataCount++;
                } else {
                    return false;
                }
            } else {
                return false;
            }
        }

        return bookWithDataCount == 2;
    }*/
    //?}

    //? if >=26.1 {
    @Override
    public ItemStack assemble(CraftingInput input) {
        if (!PlatformBridge.areMapBooksReady()) return ItemStack.EMPTY;
        ItemStack result = new ItemStack(ModItems.MAP_BOOK.get(), 1);

        CompoundTag tag = new CompoundTag();
        tag.putBoolean("PendingMerge", true);
        result.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));

        result.set(DataComponents.CUSTOM_NAME, Component.translatable("item.simplemap.merged_book_map"));
        return result;
    }
    //?} elif >=1.21.1 {
    /*@Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider registries) {
        if (!PlatformBridge.areMapBooksReady()) return ItemStack.EMPTY;
        ItemStack result = new ItemStack(ModItems.MAP_BOOK.get(), 1);

        CompoundTag tag = new CompoundTag();
        tag.putBoolean("PendingMerge", true);
        result.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));

        result.set(DataComponents.CUSTOM_NAME, Component.translatable("item.simplemap.merged_book_map"));
        return result;
    }
    *///?} else {
    /*@Override
    public ItemStack assemble(CraftingContainer input, RegistryAccess registries) {
        if (!PlatformBridge.areMapBooksReady()) return ItemStack.EMPTY;
        ItemStack result = new ItemStack(ModItems.MAP_BOOK.get(), 1);

        CompoundTag tag = new CompoundTag();
        tag.putBoolean("PendingMerge", true);
        result.setTag(tag);

        result.setHoverName(Component.translatable("item.simplemap.merged_book_map"));
        return result;
    }*/
    //?}

    //? if <1.21.11 {
    /*@Override
    public boolean canCraftInDimensions(int width, int height) {
        return width * height >= 2;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return ModRecipes.MERGE_RECIPE.get();
    }
    *///?} else {
    @Override
    public RecipeSerializer<MergeMapBooksRecipe> getSerializer() {
        return ModRecipes.MERGE_RECIPE.get();
    }
    //?}
}
