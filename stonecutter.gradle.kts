plugins {
	id("dev.kikugie.stonecutter")
	id("net.fabricmc.fabric-loom") version "1.19-SNAPSHOT" apply false
	id("net.fabricmc.fabric-loom-remap") version "1.19-SNAPSHOT" apply false
	id("net.neoforged.moddev") version "2.0.148" apply false
	id("net.neoforged.moddev.legacyforge") version "2.0.148" apply false
}

// Keep active version at 26.3 (one-way renames below translate 26.3 -> older versions).
stonecutter active "26.3"

stonecutter parameters {
	val loader = when {
		current.project.endsWith("-neoforge") -> "neoforge"
		current.project.endsWith("-forge") -> "forge"
		else -> "fabric"
	}
	constants.match(loader, "fabric", "neoforge", "forge")

	// One-way API renames from 26.3 -> older versions
	val before263 = listOf(
		"\\bcom\\.mojang\\.renderpearl\\.api\\.GpuFormat\\b" to "com.mojang.blaze3d.GpuFormat",
		"\\bcom\\.mojang\\.renderpearl\\.api\\.device\\.GpuDevice\\b" to "com.mojang.blaze3d.systems.GpuDevice",
		"\\bcom\\.mojang\\.renderpearl\\.api\\.pipeline\\.PrimitiveTopology\\b" to "com.mojang.blaze3d.PrimitiveTopology",
		"\\bcom\\.mojang\\.renderpearl\\.api\\.pipeline\\.IndexType\\b" to "com.mojang.blaze3d.IndexType",
		"\\bcom\\.mojang\\.renderpearl\\.api\\.pipeline\\.CompareOp\\b" to "com.mojang.blaze3d.platform.CompareOp",
		"\\bcom\\.mojang\\.renderpearl\\.api\\.pipeline\\.BlendFactor\\b" to "com.mojang.blaze3d.platform.BlendFactor",
		"\\bcom\\.mojang\\.renderpearl\\.api\\.pipeline\\.UniformType\\b" to "com.mojang.blaze3d.shaders.UniformType",
		"\\bcom\\.mojang\\.renderpearl\\.api\\.commands\\." to "com.mojang.blaze3d.systems.",
		"\\bcom\\.mojang\\.renderpearl\\.api\\.buffers\\." to "com.mojang.blaze3d.buffers.",
		"\\bcom\\.mojang\\.renderpearl\\.api\\.vertex\\." to "com.mojang.blaze3d.vertex.",
		"\\bcom\\.mojang\\.renderpearl\\.api\\.pipeline\\." to "com.mojang.blaze3d.pipeline.",
		"\\bcom\\.mojang\\.renderpearl\\.api\\.textures\\." to "com.mojang.blaze3d.textures.",
		"\\bcom\\.mojang\\.renderpearl\\.backend\\.opengl\\." to "com.mojang.blaze3d.opengl.",
		"\\bPushReaction\\.POPPED\\b" to "PushReaction.DESTROY",
		"\\.keycode\\(\\)" to ".scancode()",
	)

	val before262 = listOf(
		"\\.gui\\.setScreen\\(" to ".setScreen(",
		"\\.gui\\.screen\\(\\)" to ".screen",
		"\\.gui\\.overlay\\(\\)" to ".getOverlay()",
		"\\.mainCamera\\(\\)" to ".getMainCamera()",
		"\\.gui\\.hud\\." to ".gui.",
		"\\bEntityTypes\\.([A-Z][A-Z0-9_]*)" to "EntityType.$1",
		"import net\\.minecraft\\.world\\.entity\\.EntityTypes;" to "import net.minecraft.world.entity.EntityType;",
		"\\bTestDedicatedServerConnection\\b" to "TestServerConnection",
	)

	val before26 = listOf(
		"\\bGuiGraphicsExtractor\\b" to "GuiGraphics",
		"\\b(guiGraphics|graphics)\\.text\\(" to "$1.drawString(",
		"\\b(guiGraphics|graphics)\\.centeredText\\(" to "$1.drawCenteredString(",
		"\\b(guiGraphics|graphics)\\.outline\\(" to "$1.renderOutline(",
		"\\b(guiGraphics|graphics)\\.fakeItem\\(" to "$1.renderFakeItem(",
		"\\bChunkPos\\.pack\\(" to "ChunkPos.asLong(",
		"\\.getOverworldClockTime\\(\\)" to ".getDayTime()",
		"\\.getLightDampening\\(\\)" to ".getLightBlock()",
		"\\bScreenEvents\\.afterExtract\\(" to "ScreenEvents.afterRender(",
		"\\bextractRenderState\\(" to "render(",
		"\\bextractBackground\\(" to "renderBackground(",
		"import net\\.minecraft\\.client\\.renderer\\.state\\.gui\\.GuiElementRenderState;" to "import net.minecraft.client.gui.render.state.GuiElementRenderState;",
		"\\.addGuiElement\\(" to ".submitGuiElement(",
		"import net\\.fabricmc\\.fabric\\.api\\.client\\.keymapping\\.v1\\.KeyMappingHelper;" to "import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;",
		"\\bKeyMappingHelper\\.registerKeyMapping\\(" to "KeyBindingHelper.registerKeyBinding(",
		"import net\\.fabricmc\\.fabric\\.api\\.client\\.command\\.v2\\.ClientCommands;" to "import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;",
		"\\bClientCommands\\." to "ClientCommandManager.",
		"import net\\.fabricmc\\.fabric\\.api\\.creativetab\\.v1\\.CreativeModeTabEvents;" to "import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;",
		"\\bCreativeModeTabEvents\\.modifyOutputEvent\\(" to "ItemGroupEvents.modifyEntriesEvent(",
		"\\bPayloadTypeRegistry\\.clientboundPlay\\(" to "PayloadTypeRegistry.playS2C(",
		"\\bPayloadTypeRegistry\\.serverboundPlay\\(" to "PayloadTypeRegistry.playC2S(",
	)

	val before1_21_11 = listOf(
		"\\bIdentifier\\b" to "ResourceLocation",
		"\\b(read|write)Identifier\\b" to "$1ResourceLocation",
		"\\.identifier\\(\\)" to ".location()",
		"\\bgetMinY\\(\\)" to "getMinBuildHeight()",
		"\\.getMaxY\\(\\)" to ".getMaxBuildHeight() - 1",
		"\\.isClientSide\\(\\)" to ".isClientSide",
		"\\.assertOnRenderThread\\(\\)" to ".assertOnRenderThreadOrInit()",
		"\\.isOnRenderThread\\(\\)" to ".isOnRenderThreadOrInit()",
		"\\.lookupOrThrow\\(" to ".registryOrThrow(",
		"(BuiltInRegistries\\.[A-Z_]+)\\.getValue\\(" to "$1.get(",
		"\\b(biomeRegistry|registry|reg)\\.getValue\\(" to "$1.get(",
		"\\.grassColorOverride\\(\\)" to ".getGrassColorOverride()",
		"\\.foliageColorOverride\\(\\)" to ".getFoliageColorOverride()",
		"\\.waterColor\\(\\)" to ".getWaterColor()",
		"new ChatScreen\\(([^,]+),\\s*false\\)" to "new ChatScreen($1)",
		"Minecraft\\.getInstance\\(\\)\\.hasShiftDown\\(\\)" to "net.minecraft.client.gui.screens.Screen.hasShiftDown()",
		"\\.pose\\(\\)\\.pushMatrix\\(\\)" to ".pose().pushPose()",
		"\\.pose\\(\\)\\.popMatrix\\(\\)" to ".pose().popPose()",
		"\\.pose\\(\\)\\.translate\\(([^,;]+),\\s*([^,;]+)\\);" to ".pose().translate($1, $2, 0.0f);",
		"\\.pose\\(\\)\\.scale\\(([^,;]+),\\s*([^,;]+)\\);" to ".pose().scale($1, $2, 1.0f);",
		"\\.level\\(\\)\\.getServer\\(\\)" to ".getServer()",
		"\\.getCooldowns\\(\\)\\.addCooldown\\(new ItemStack\\(([^)]+)\\)," to ".getCooldowns().addCooldown($1,",
		"\\bcom\\.mojang\\.blaze3d\\.opengl\\.GlStateManager\\b" to "com.mojang.blaze3d.platform.GlStateManager",
	)

	val before1_21_1 = listOf(
		"\\bnet\\.minecraft\\.world\\.level\\.chunk\\.status\\.ChunkStatus\\b" to "net.minecraft.world.level.chunk.ChunkStatus",
		"\\bTransparentBlock\\b" to "HalfTransparentBlock",
		"(?:net\\.minecraft\\.resources\\.)?\\b(Identifier|ResourceLocation)\\.fromNamespaceAndPath\\(" to "new net.minecraft.resources.ResourceLocation(",
		"(?:net\\.minecraft\\.resources\\.)?\\b(Identifier|ResourceLocation)\\.parse\\(" to "new net.minecraft.resources.ResourceLocation(",
		"net\\.minecraft\\.nbt\\.NbtIo\\.read\\(dis,\\s*net\\.minecraft\\.nbt\\.NbtAccounter\\.unlimitedHeap\\(\\)\\)" to "net.minecraft.nbt.NbtIo.read(dis)",
		"\\bGenericMessageScreen\\b" to "GenericDirtMessageScreen",
		"\\.hasRenderedAllSections\\(\\)" to ".hasRenderedAllChunks()",
		"\\b(minecraft|mc)\\.disconnect\\(" to "$1.clearLevel(",
		"\\bMath\\.clamp\\(" to "net.minecraft.util.Mth.clamp(",
	)

	for ((renamedIn, renames) in listOf(
		"26.3" to before263,
		"26.2" to before262,
		"26.1" to before26,
		"1.21.11" to before1_21_11,
		"1.21.1" to before1_21_1,
	)) {
		for ((pattern, older) in renames) {
			replacements.regex(current.parsed < renamedIn) {
				replace(pattern, older, "(?!)", "never")
			}
		}
	}

	// One-way API renames from 26.3 -> 26.4+
	val since264 = listOf(
		"import net\\.minecraft\\.client\\.renderer\\.RenderPipelines;" to "import net.minecraft.client.gui.GuiPipeline;",
		"net\\.minecraft\\.client\\.renderer\\.RenderPipelines\\.GUI_TEXTURED" to "net.minecraft.client.gui.GuiPipeline.TEXTURED",
		"\\bRenderPipelines\\.GUI_TEXTURED\\b" to "GuiPipeline.TEXTURED",
		"import com\\.mojang\\.renderpearl\\.api\\.vertex\\.VertexFormat;" to "import com.mojang.blaze3d.vertex.VertexFormat;",
		"\\.getNoiseBiome\\(" to ".getBiome(",
		"\\bisHoveredOrFocused\\(\\)" to "(isHovered() || isFocused())",
		"\\b(?!(?:top|output)\\b)([A-Za-z0-9_]+)\\.visible\\s*=\\s*([^;]+);" to "$1.setVisible($2);",
		"(!?)\\b(?!(?:top|output)\\b)([A-Za-z0-9_]+)\\.visible\\b" to "$1$2.isVisible()",
		"super\\.extractRenderState\\(([^,\\r\\n)]+),\\s*[^,\\r\\n)]+,\\s*[^,\\r\\n)]+,\\s*[^)\\r\\n]+\\)" to "super.extractRenderState($1)",
		"super\\.extractBackground\\(([^,\\r\\n)]+),\\s*[^,\\r\\n)]+,\\s*[^,\\r\\n)]+,\\s*[^)\\r\\n]+\\)" to "super.extractBackground($1)",
		"slimeSeedInputBox\\.extractRenderState\\(([^,\\r\\n)]+),\\s*[^,\\r\\n)]+,\\s*[^,\\r\\n)]+,\\s*[^)\\r\\n]+\\)" to "slimeSeedInputBox.extractRenderState($1)",
	)
	for ((pattern, newer) in since264) {
		replacements.regex(current.parsed >= "26.4") {
			replace(pattern, newer, "(?!)", "never")
		}
	}

	val forgePackages = listOf(
		"\\bnet\\.neoforged\\.fml\\." to "net.minecraftforge.fml.",
		"\\bnet\\.neoforged\\.neoforge\\.client\\." to "net.minecraftforge.client.",
	)
	for ((pattern, forge) in forgePackages) {
		replacements.regex(loader == "forge") {
			replace(pattern, forge, "(?!)", "never")
		}
	}
}

if (gradle.startParameter.taskNames.any { "active project" in it }) evaluationDependsOnChildren()
