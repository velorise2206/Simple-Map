package com.velorise.simplemap.item;
//? if >=1.21.11 {

import com.velorise.simplemap.MapBookHooks;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;

import java.util.function.Consumer;

public class MapBookItem extends Item {
    public MapBookItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
        CompoundTag tag = customData != null ? customData.copyTag() : null;

        if (tag == null || !tag.contains("MapBookID")) {
            if (!level.isClientSide()) {
                //? if >=26.1 {
                player.sendSystemMessage(Component.translatable("gui.simplemap.book.invalid"));
                //?} else {
                //player.displayClientMessage(Component.translatable("gui.simplemap.book.invalid"), false);
//?}
            }
            return InteractionResult.FAIL;
        }

        if (level.isClientSide()) {
            MapBookHooks.useWrittenBook(player, hand, stack, this);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public void onCraftedBy(ItemStack stack, Player player) {
        super.onCraftedBy(stack, player);
        com.velorise.simplemap.PlatformBridge.onMapBookCrafted(stack, player.level(), player);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
            Consumer<Component> tooltipAdder, TooltipFlag tooltipFlag) {
        CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
        CompoundTag tag = customData != null ? customData.copyTag() : null;
        if (tag == null || !tag.contains("MapBookID")) {
            tooltipAdder.accept(Component.translatable("item.simplemap.book_map.no_data"));
            return;
        }

        String bookId = tag.getString("MapBookID").orElse("");
        tooltipAdder.accept(Component.translatable("item.simplemap.book_map.map_id",
                bookId.substring(0, Math.min(8, bookId.length())) + "..."));
        tag.getString("OwnerName").ifPresent(owner ->
                tooltipAdder.accept(Component.translatable("item.simplemap.book_map.owner", owner)));
        tooltipAdder.accept(Component.translatable("item.simplemap.book_map.right_click_hint"));
        tooltipAdder.accept(Component.translatable("item.simplemap.book_map.shift_right_click_hint"));
    }
}

//?} elif >=1.21.1 {
/*

import com.velorise.simplemap.MapBookHooks;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;

import java.util.List;

public class MapBookItem extends Item {
    public MapBookItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
        CompoundTag tag = customData != null ? customData.copyTag() : null;

        if (tag == null || !tag.contains("MapBookID")) {
            if (!level.isClientSide) {
                player.sendSystemMessage(Component.translatable("gui.simplemap.book.invalid"));
            }
            return InteractionResultHolder.fail(stack);
        }

        if (level.isClientSide) {
            MapBookHooks.useWrittenBook(player, hand, stack, this);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void onCraftedBy(ItemStack stack, Level level, Player player) {
        super.onCraftedBy(stack, level, player);
        com.velorise.simplemap.PlatformBridge.onMapBookCrafted(stack, level, player);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context,
            List<Component> tooltipComponents, TooltipFlag tooltipFlag) {
        CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
        CompoundTag tag = customData != null ? customData.copyTag() : null;
        if (tag == null || !tag.contains("MapBookID")) {
            tooltipComponents.add(Component.translatable("item.simplemap.book_map.no_data"));
            return;
        }

        String bookId = tag.getString("MapBookID");
        tooltipComponents.add(Component.translatable("item.simplemap.book_map.map_id",
                bookId.substring(0, Math.min(8, bookId.length())) + "..."));
        if (tag.contains("OwnerName")) {
            tooltipComponents.add(Component.translatable("item.simplemap.book_map.owner", tag.getString("OwnerName")));
        }
        tooltipComponents.add(Component.translatable("item.simplemap.book_map.right_click_hint"));
        tooltipComponents.add(Component.translatable("item.simplemap.book_map.shift_right_click_hint"));
    }
}

*/
//?} else {
/*
import com.velorise.simplemap.MapBookHooks;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public class MapBookItem extends Item {
    public MapBookItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        CompoundTag tag = stack.getTag();

        if (tag == null || !tag.contains("MapBookID")) {
            if (!level.isClientSide) {
                player.sendSystemMessage(Component.translatable("gui.simplemap.book.invalid"));
            }
            return InteractionResultHolder.fail(stack);
        }

        if (level.isClientSide) {
            MapBookHooks.useWrittenBook(player, hand, stack, this);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void onCraftedBy(ItemStack stack, Level level, Player player) {
        super.onCraftedBy(stack, level, player);
        com.velorise.simplemap.PlatformBridge.onMapBookCrafted(stack, level, player);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level,
            List<Component> tooltipComponents, TooltipFlag tooltipFlag) {
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.contains("MapBookID")) {
            tooltipComponents.add(Component.translatable("item.simplemap.book_map.no_data"));
            return;
        }

        String bookId = tag.getString("MapBookID");
        tooltipComponents.add(Component.translatable("item.simplemap.book_map.map_id",
                bookId.substring(0, Math.min(8, bookId.length())) + "..."));
        if (tag.contains("OwnerName")) {
            tooltipComponents.add(Component.translatable("item.simplemap.book_map.owner", tag.getString("OwnerName")));
        }
        tooltipComponents.add(Component.translatable("item.simplemap.book_map.right_click_hint"));
        tooltipComponents.add(Component.translatable("item.simplemap.book_map.shift_right_click_hint"));
    }
}
*/
//?}
