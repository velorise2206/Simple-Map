package com.velorise.simplemap.gameshim.mixin;

import com.mojang.blaze3d.platform.Window;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.velorise.simplemap.gameshim.GameShim;
import com.velorise.simplemap.gameshim.ShimThreading;
import com.velorise.simplemap.gameshim.WindowHooks;
import net.minecraft.client.Minecraft;

@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
	@Shadow
	@Final
	private Window window;

	/** The test thread's work runs at the start of every frame, the game's blocking ones included. */
	@Inject(method = "runTick", at = @At("HEAD"))
	private void simplemap$runTestTasks(boolean tick, CallbackInfo ci) {
		ShimThreading.runClientTasks();
	}

	@Inject(method = "runTick", at = @At("RETURN"))
	private void simplemap$frameDrawn(boolean tick, CallbackInfo ci) {
		ShimThreading.onFrameEnd();
	}

	//? if <1.21.5 {
	/*// The frame is drawn at the size the test set, and shown at the real window's size. From
	// 1.21.5 the OpenGL and Vulkan backends show it (GlPresentMixin, VulkanPresentMixin).
	@ModifyArg(method = "runTick", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/pipeline/RenderTarget;blitToScreen(II)V"), index = 0)
	private int simplemap$showAtRealWidth(int width) {
		return ((WindowHooks) (Object) window).simplemap$realFramebufferWidth();
	}

	@ModifyArg(method = "runTick", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/pipeline/RenderTarget;blitToScreen(II)V"), index = 1)
	private int simplemap$showAtRealHeight(int height) {
		return ((WindowHooks) (Object) window).simplemap$realFramebufferHeight();
	}
	*///?}

	//? if >=26.2 {
	// Exit code 1 if a test failed, 2 if the game closed before the tests finished. From 26.2 the
	// game leaves main() instead of calling System.exit, so the shim exits once it has closed.
	@Inject(method = "exitWorldAndClose", at = @At("RETURN"))
	private void simplemap$testExitCode(CallbackInfo ci) {
		int code = GameShim.exitCode(0);
		if (code != 0) {
			System.exit(code);
		}
	}
	//?} else {
	/*// Exit code 1 if a test failed, 2 if the game closed before the tests finished.
	@ModifyArg(method = "destroy", at = @At(value = "INVOKE", target = "Ljava/lang/System;exit(I)V", remap = false))
	private int simplemap$testExitCode(int code) {
		return GameShim.exitCode(code);
	}
	*///?}
}
