package com.velorise.simplemap.gameshim.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import net.minecraft.client.MouseHandler;
//? if >=1.21.9 {
import net.minecraft.client.input.MouseButtonInfo;
//?}

/** The window system callbacks the mouse handler registers, for simulated input. */
@Mixin(MouseHandler.class)
public interface MouseHandlerAccessor {
	@Accessor("xpos")
	double simplemap$getXpos();

	@Accessor("ypos")
	double simplemap$getYpos();

	//? if >=1.21.9 {
	@Invoker("onButton")
	void simplemap$onButton(long window, MouseButtonInfo button, int action);
	//?} else {
	/*@Invoker("onPress")
	void simplemap$onPress(long window, int button, int action, int mods);
	*///?}

	@Invoker("onScroll")
	void simplemap$onScroll(long window, double xOffset, double yOffset);

	//? if >=26.3 {
	@Invoker("onMove")
	void simplemap$onMove(long window, double x, double y, double deltaX, double deltaY);
	//?} else {
	/*@Invoker("onMove")
	void simplemap$onMove(long window, double x, double y);
	*///?}
}
