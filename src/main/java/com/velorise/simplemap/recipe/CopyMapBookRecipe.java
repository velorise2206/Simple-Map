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
import net.minecraft.world.item.ItemStack;
//? if >=1.21.1 {
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.CraftingInput;
//?}
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

public class CopyMapBookRecipe extends CustomRecipe {
    //? if >=26.1 {
    public static final CopyMapBookRecipe INSTANCE = new CopyMapBookRecipe();
    public static final MapCodec<CopyMapBookRecipe> CODEC = MapCodec.unit(INSTANCE);
    public static final StreamCodec<RegistryFriendlyByteBuf, CopyMapBookRecipe> STREAM_CODEC = StreamCodec.unit(INSTANCE);

    public CopyMapBookRecipe() {
        super();
    }
    //?} elif >=1.21.1 {
    /*public CopyMapBookRecipe(CraftingBookCategory category) {
        super(category);
    }
    *///?} else {
    /*public CopyMapBookRecipe(ResourceLocation id, CraftingBookCategory category) {
        super(id, category);
    }
    *///?}

    //? if >=1.21.1 {
    @Override
    public boolean matches(CraftingInput input, Level level) {
        if (!PlatformBridge.areMapBooksReady()) return false;
        int bookWithDataCount = 0;
        int emptyBookCount = 0;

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
            } else if (stack.is(ModItems.EMPTY_MAP_BOOK.get())) {
                emptyBookCount++;
            } else {
                return false;
            }
        }

        return bookWithDataCount == 1 && emptyBookCount == 1;
    }
    //?} else {
    /*@Override
    public boolean matches(CraftingContainer input, Level level) {
        if (!PlatformBridge.areMapBooksReady()) return false;
        int bookWithDataCount = 0;
        int emptyBookCount = 0;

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
            } else if (stack.is(ModItems.EMPTY_MAP_BOOK.get())) {
                emptyBookCount++;
            } else {
                return false;
            }
        }

        return bookWithDataCount == 1 && emptyBookCount == 1;
    }*/
    //?}

    //? if >=26.1 {
    @Override
    public ItemStack assemble(CraftingInput input) {
    //?} elif >=1.21.1 {
    /*@Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider registries) {
    *///?} else {
    /*@Override
    public ItemStack assemble(CraftingContainer input, RegistryAccess registries) {
    *///?}
        if (!PlatformBridge.areMapBooksReady()) return ItemStack.EMPTY;
        ItemStack sourceBook = ItemStack.EMPTY;

        //? if >=1.21.1 {
        for (int i = 0; i < input.size(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) continue;

            if (stack.is(ModItems.MAP_BOOK.get())) {
                sourceBook = stack;
                break;
            }
        }

        if (sourceBook.isEmpty()) return ItemStack.EMPTY;

        ItemStack result = new ItemStack(ModItems.MAP_BOOK.get(), 2);

        // Copy custom NBT data components
        CustomData customData = sourceBook.get(DataComponents.CUSTOM_DATA);
        if (customData != null) {
            result.set(DataComponents.CUSTOM_DATA, customData);
        }

        // Copy custom name component
        if (sourceBook.has(DataComponents.CUSTOM_NAME)) {
            result.set(DataComponents.CUSTOM_NAME, sourceBook.get(DataComponents.CUSTOM_NAME));
        }

        return result;
        //?} else {
        /*for (int i = 0; i < input.getContainerSize(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) continue;

            if (stack.is(ModItems.MAP_BOOK.get())) {
                sourceBook = stack;
                break;
            }
        }

        if (sourceBook.isEmpty()) return ItemStack.EMPTY;

        ItemStack result = new ItemStack(ModItems.MAP_BOOK.get(), 2);

        CompoundTag sourceTag = sourceBook.getTag();
        if (sourceTag != null) {
            result.setTag(sourceTag.copy());
        }

        if (sourceBook.hasCustomHoverName()) {
            result.setHoverName(sourceBook.getHoverName());
        }

        return result;*/
        //?}
    }

    //? if <1.21.11 {
    /*@Override
    public boolean canCraftInDimensions(int width, int height) {
        return width * height >= 2;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return ModRecipes.COPY_RECIPE.get();
    }
    *///?} else {
    @Override
    public RecipeSerializer<CopyMapBookRecipe> getSerializer() {
        return ModRecipes.COPY_RECIPE.get();
    }
    //?}
}
