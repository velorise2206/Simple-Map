# Changelog

All notable changes to **Simple Map** will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

---

## [2.4.0] - 2026-12-31

### Added
- **3-Tier Safe Teleport (Client + Server + Paper)**: Added safe teleportation for unexplored map coordinates with a `safeTeleport` toggle in Settings, client-side slow-fall / safe-height landing fallback, server-side mod safe-Y resolution, and Paper companion plugin support.
- **Multiplayer World Identity & World Profile Linker/Merger**: Added 3-layer multiplayer world matching — server-sent world UUID (`simplemap:world_identity` in mod & Paper plugin), automatic `hashedSeed` detection (`<26.4`) when connecting via different addresses (e.g., LAN IP vs tunnel domain), an interactive seed-match banner on the Fullscreen Map, and a **World Profiles** screen to link or merge saved map folders cleanly across all 10 localizations.
- **Cross-Dimension Player Marker**: Rendered the player marker on the Fullscreen Map when viewing another dimension (e.g., Overworld ↔ Nether) using scaled coordinates.
- **Paper Companion Plugin (`simple-map-paper-2.4.0.jar`)**: Added `simplemap:world_identity` server UUID handshake and server-side Safe Teleport handling.

### Performance & Rendering
- **Large-Map FPS Stability & Atlas/Residency Overhaul**: Fixed a render-thread eviction spin-loop in `MapResidencyManager.enforceBudget()`, eliminated `SurfaceLeafAtlas` full-atlas quarantine stalls with proactive headroom release, raised the balanced VRAM residency ceiling, added fullscreen GPU/source/region cache teardown on map close (`trimForGameplay`), protected the player's minimap neighborhood during wide panning, throttled background worker concurrency, stopped offscreen branch GPU reservation spam, and disabled write-only `.smr2` container writes by default.
- **Block Colors Mode Switch Optimization**: Eliminated CPU spikes and far-region loading stalls when switching Block Colors styles (`Accurate` / `Vanilla`).

### Fixed
- **Waypoint Icon Sub-Pixel Jitter**: Switched waypoint icons on the Fullscreen Map, Minimap, and HUD to sub-pixel float pose translation instead of integer rounding at `1.0x` scale, matching the smooth movement of the Red-X pin.
- **Clickable Chat Coordinates**: Supported decimal coordinates and cross-segment `Component` text matching (such as `/tp` feedback messages).
- **`1.21.11`–`26.4` Minimap Visibility & Layering**: Checked `debugEntries.isOverlayVisible()` so `F3+B` / `F3+G` no longer hides the minimap, and separated square minimap frame, backdrop, terrain, and HUD render strata via `nextStratum()`.

---

## [2.3.2] - 2026-12-29

> **Note:** This maintenance release targets Minecraft `26.1`–`26.4.1` (Fabric & NeoForge). Earlier Minecraft versions (`1.20.1`–`1.21.11`) remain on `2.3.0`.

### Added
- **Mod Menu Config Integration (`26.1`–`26.4` Fabric)**: Re-enabled optional Mod Menu integration (`SimpleMapModMenuIntegration`) and `fabric.mod.json` entrypoint/suggestion across all unobfuscated Fabric editions (`26.1`–`26.4.1`), restoring the in-game Mods-list Settings button when Mod Menu is installed.

### Fixed
- **NeoForge `26.4` / `26.4.1` Startup Crash (`RegisterHudLayersEvent`)**: Updated the NeoForge `26.4` edition to target `26.4.1.7-beta` (range `[26.4.0.34-beta,26.5)`), migrating HUD layer registration from the removed `RegisterGuiLayersEvent` / `VanillaGuiLayers` to `RegisterHudLayersEvent` / `VanillaHudLayers` and updating `ModRecipes` to `DeferredRegister.create(Registries.RECIPE_SERIALIZER, ...)`.
- **Fabric `26.1`–`26.4` Clickable Chat Coordinates**: Fixed `SimpleMapChatComponentMixin` failing to inject on Minecraft `26.1`–`26.4` (where `ChatComponent.addMessageToQueue` changed signature), restoring client-side clickable chat coordinates in Multiplayer/LAN, and expanded localized dimension inference (`in` / `ở` / `dans` / `en` / `bei` / `на` with word-boundary matching).
- **Packet Mixin Hardening & Unload Deduplication**: Removed silent `require = 0` from `handleBlockEntityData` and moved `handleForgetLevelChunk` (`26.3`–`26.4`) after `PacketUtils.ensureRunningOnSameThread(...)` so chunk unload events no longer fire twice (Netty IO + client thread).
- **Modded Fullbright Dimension Detection (`26.1`+)**: Replaced the removed `ClientLevel.effects().forceBrightLightmap()` reflection on `26.1`+ with direct `DimensionType.skybox() == Skybox.END || ambientLight() >= 0.95f` checks.

---

## [2.3.1] - 2026-12-22

> **Note:** This hotfix targets Minecraft `26.4` / `26.4.1` (Fabric & NeoForge). Earlier Minecraft versions (`1.20.1`–`26.3`) remain on `2.3.0`.

### Fixed
- **Minecraft `26.4.x` Anvil `.mca` Chunk Status Parsing**: Updated both `FastAnvilNbtReader` (Cave Mode) and `MapManager` (Surface `.mca` backfill) to read Minecraft `26.4`'s renamed lowercase root `"status"` NBT key alongside legacy `"Status"`. Fixes Cave Mode getting stuck on infinite loading spinners, prevents `26.4` saves from overwriting existing `512×512` cave regions to black around the player on upgraded worlds, and eliminates the continuous `.mca` re-slice memory allocation spike.
- **Minecraft `26.4.x` Per-Block Section Biomes**: Added automatic detection for `26.4`'s `16×16×16` (4,096-entry) per-block `biomes.data` layout alongside `<=26.3`'s `4×4×4` (64-entry) layout in both Cave and Surface `.mca` section decoders, fixing mismatched water, grass, and biome tints on `26.4` worlds.
- **Empty `.mca` Cave Re-Slice Loop Guard**: Stamped `.mca` metadata and marked regions sliced even when a region file contains zero full chunks yet, preventing repeated background re-slice loops until Minecraft writes new chunk data to disk.

---

## [2.3.0] - 2026-12-07

### Added
- **Minecraft 26.4 (Fabric) Support**: Added Minecraft `26.4` Fabric support including Renderpearl/Vulkan compatibility and `26.4` teleport command permission checking.
- **PNG Map Export**: Added an **Export PNG** toolbar button and right-click drag area selection (`Selection`, `Current View`, or `Full Map`) to export Surface or Cave maps as high-resolution PNG images (up to `8192×8192` px), with offline `.mca` region fallback for full-map surface exports.
- **Chunk Grid & Slime Chunk Overlay**: Added a cycling **Chunk Grid** overlay (`Off` → `Grid` → `Grid + Slime`) with automatic Singleplayer seed detection and persistent per-server seed entry for Multiplayer.
- **Waypoint Groups / Sets**: Added waypoint group tags in the Waypoint Manager with a group filter (`Set: All`) and Shift-click visibility toggle.
- **Minimap Biome & Game Time HUD**: Added options to display the current **Biome** and **Game Time** (`Off` / `24h` / `12h` / `Day + 24h`) beneath the minimap coordinates.
- **Custom Teleport Command**: Added a configurable teleport command template in Settings supporting `{x}`, `{y}`, `{z}`, `{dim}`, and `{player}` placeholders for servers using custom teleport commands (e.g. `/tppos`).
- **Dynamic Cave Depth Icon**: Added a dimension-aware depth fill indicator on the fullscreen cave toggle icon reflecting the current Y layer.

### Changed
- **4-Tab Uniform Settings Layout**: Reorganized Settings into 4 uniform half-width tabs (**Map**, **HUD**, **Style**, **System**) and renamed **Coords** → **HUD**, **Colors** → **Style**, and **Ring** → **Frame**.
- **Unified Stonecutter Workspace**: Consolidated all 13 Minecraft (`1.20.1`–`26.4`) and loader (`Fabric` / `NeoForge` / `Forge`) editions into a single shared Stonecutter project.

### Performance & Rendering
- **LZ4 Vertical-Run Cave Archive (`.scvr`)**: Added Singleplayer 3D vertical-run cave caching for near-instant projection across arbitrary Top-Y levels and `FULL` cave mode without reopening `.mca` files, alongside faster PBO texture staging and improved ocean water depth accuracy.
- **Sharper Surface Zoom & Center-Out Loading**: Improved fullscreen LOD sharpness with square corner backfill, disabled coarse underlays at close zoom, and prioritized surface chunk scanning outward in concentric rings from the player.

### Fixed
- **Multiplayer Fullscreen Surface Streaming**: Fixed slow surface loading, outer-ring cutoff, and `16×16` scan holes in Multiplayer/LAN by aligning Surface scan radius with Cave mode, switching to center-out radial seeding with deferred FIFO handling, raising fullscreen scan budgets, and gating chunk completion on successful publication.
- **`< 1.21.11` Anvil NBT Palette Decoding & Auto Self-Healing**: Fixed `ListTag.getString()` returning raw SNBT (`{Name:"minecraft:air"}` at `Y=319`) on `1.20.1` and `1.21.1`, which caused `.mca`-backfilled surface regions to render solid black, and added automatic `.smdat` self-healing from `.mca` on world load.
- **Fabric `1.20.1` HUD Mixin**: Restored HUD minimap rendering on Fabric `1.20.1`.
- **Multiplayer & Unsaved World Cave Scanning**: Fixed fullscreen Cave Mode stalling at a single `16×16` chunk per region when no local `.mca` file exists on disk (all Multiplayer servers and newly created Singleplayer worlds or freshly entered dimensions before first save).
- **Add Waypoint Narrow-Window Layout**: Clamped the map interaction hint and simplified the Group input placeholder in `AddWaypointScreen` so text no longer clips on narrow windows.
- **Far-Coordinate Precision & Idle Map Stability**: Eliminated float32 map jitter near world borders (`±29,000,000`) and prevented visible `64×64` map tiles from disappearing while standing idle.
- **Cave Y-Boundary Scrubbing & 26.3 Right-Click Menu**: Fixed black flashes when dragging across 16-block cave Y boundaries, fixed right-click popup layering on Minecraft `26.3`, and widened clickable chat coordinates to support 8-digit values (`±30,000,000`).

---

## [2.2.0] - 2026-11-29

### Added
- **HUD Waypoints — Off / Locator Bar / In-World ([#9](https://github.com/velorise2206/Simple-Map/issues/9))**: Added a `HUD Waypoints` mode in Settings that renders waypoints, your active red-X Pin, and death markers directly on the HUD even when the minimap is hidden.
  - **Locator Bar Mode**: Displays a compact vanilla-inspired compass bar at the top of the screen with directional markers and active Pin / Death icons.
  - **In-World Mode**: Projects waypoints into 3D world space with compact unfocused icons, smooth crosshair-focus scaling and label/distance reveal, depth sorting, and automatic fade-out when within 2.5 blocks.
- **Fullscreen Go-To Coordinates & Direct Cave Y Input**: Added a Go-To Coordinates jump control on the fullscreen map and an inline Cave `Y` level input box that automatically appears next to the Dimension selector in Cave / Full modes.
- **Framed LZ4 Disk Cache, Cave Branch Cache (`.scbr`) & Surface `.mca` Backfill**: Replaced GZIP `.scdat` compression with a pure-Java framed LZ4 format (`SCLZ`, seamlessly reading legacy GZIP `.scdat` files), added persistent LZ4-compressed L2/L3 cave branch disk caches (`branches/<band>/*.scbr`) for near-instant far-zoom rendering on world reload, and enabled offline `.mca` surface backfill for Overworld and The End in Singleplayer.
- **Paper Companion Plugin Nether & Respawn Sync (`simple-map-paper-2.2.0.jar`)**: Added configurable `nether-cave-mode` enforcement and automatic `PlayerRespawnEvent` config re-sync across Paper / Spigot / Purpur / Folia servers.

### Performance & Rendering
- **Center-Out Cave Streaming, 6-Thread Bulk `.mca` Slicing & Async PBO Ring**: Reworked `.mca` cave slicing to stream center-out in `64×512` strips with up to 6 priority `SimpleMap-CaveIO` worker threads and bulk `.mca` reads, enabled async PBO ring (`4` buffers) uploads across `1.21.11`–`26.3` (including `ValidationGpuTexture` unwrapping), prioritized branch uploads at far zoom (`< 0.5x`), and prevented L0 leaf fallback explosions below `0.125x` scale.
- **Lazy Cave Metadata Compaction & Heap-Adaptive Region Cache**: Lazily allocated and automatically compacted `1.25 MiB` of raw `heights`/`blockIds`/`biomeIds` metadata on clean inactive Y layers (~55% less heap per cached region) with heap-adaptive region cache limits (`80–224` regions), cutting GC pause spikes by up to 60% during rapid multi-layer cave scrubbing.
- **Up to 7× Lower GC Allocation & Smoother Panning**: Pooled `AnvilSliceBuffers` and leaf texture upload arrays, removed synchronous disk saves and legacy `GL11.glIsEnabled` readbacks (`1.20.1`/`1.21.1`), throttled minimap-lane cave IO, scaled pan momentum in screen pixels, and removed dead fullscreen FBO code.
- **Sub-Atlas UV Precision & Crisp Zoomed-In Loading**: Added `0.5`-texel UV inset on sub-atlas quads to eliminate 1px vertical bleed seams at low zoom, removed blurry branch underlays at `>= 0.5x` zoom, and eliminated stale `.scdat` flashes during Y-layer changes.

### Fixed
- **Cave Atlas Self-Eviction & Center Black Hole**: Fixed newly uploaded cave pages and branches retaining `lastAccessTime = 0` (which caused `evictOldestPage()` to immediately evict freshly uploaded center tiles within the same frame once the atlas filled), and replaced epoch-offset eviction scoring with strict priority tiers.
- **Missing Far-Zoom Cave Branches & `26.3` Heterogeneous NBT Palettes**: Re-enqueued missing L2/L3 cave branches when zooming out below `0.5x`, fixed `releaseAtlasSlot` eviction recursion, and added support for Minecraft 26.3 heterogeneous NBT `block_states.palette` list wrappers.
- **Safe Underground & Cave Teleportation**: Fixed cave teleport height resolution and synced Paper/server cave permission states without race conditions on dimension change or respawn.
- **Ocean Water Depth Seam**: Extended `waterFloorMinimum` lookup range in `.mca` cave slicing so distant ocean regions match live chunk water depth seamlessly.
- **Settings UI Overlap**: Removed redundant `"Click & Drag"` / `"Drag to move"` hint overlays that overlapped the new `HUD Waypoints` button in `MapConfigScreen`.

---

## [2.1.0] - 2026-11-24

### Added
- **Official Ports for Minecraft 1.21.11, 26.1, 26.2 & 26.3 (Fabric & NeoForge)**: Added official multi-loader editions across all four modern drops with full feature parity (surface and layered cave mapping, circular minimap, waypoints and pins, Auto Night Mode, and Map Book sharing), including 26.2 Vulkan-ready Blaze3D / `Gui`/`Hud` and 26.3 Renderpearl / SDL migrations.
- **Automatic Resource Pack Color Reload (All Loaders)**: Switching resource packs or pressing `F3+T` now automatically clears texture-sampled block color caches and refreshes visible map regions without restarting the game.
- **One-Paste 3-Coordinate Waypoint Entry (All Loaders)**: Pasting a 3-coordinate string (such as `120 64 -340`, `120, 64, -340`, or `X: 120 Y: 64 Z: -340`) into any of the `X`, `Y`, or `Z` fields in `AddWaypointScreen` now automatically splits and fills all three axes.
- **Standalone Paper / Spigot / Purpur / Folia Companion Plugin (`simple-map-paper-2.1.0.jar`)**: Added an independent server plugin under `paper/` sending `simplemap:sync_config` with `/simplemap <status|cave <off|auto|on>|reload>` and permission `simplemap.cave.bypass` (compatible with Fabric `1.20.1`–`26.3` and NeoForge `1.21.1`–`26.3`).

### Fixed
- **Vanilla Color Mode (Snow & Pure-White Blocks)**: Fixed snow and other pure-white (`0xFFFFFFFF`) blocks rendering pink in Vanilla color mode across all supported Minecraft versions.
- **[26.1+] Offline World-Save Map Reconstruction**: Resolved Anvil `.mca` region folders via `DimensionType.getStorageFolder(...)` in `MapManager` and `CaveTextureManager`, restoring distant surface backfill and offline cave slicing under Minecraft 26.x's `dimensions/<namespace>/<path>/region/` layout.
- **[26.2+] Auto Night Mode**: Switched client sky-brightness sampling to `EnvironmentAttributes.SKY_LIGHT_FACTOR` (`getValue(attr, pos)`) so daytime/nighttime and weather transitions update smoothly.
- **[1.21.11+] The End Brightness in Auto Night Mode**: Added a clean End-dimension fallback in `DimensionMapProfile.queryForceBrightLightmap` so The End retains full map visibility when `ClientLevel.effects()` is absent.
- **Cave Border Seam Stitching**: Enforced 8-neighbor FULL cave border validation in `CaveTextureManager` across all versions to eliminate tile gaps between adjacent subterranean regions.
- **Early-Quit NeoForge Crash**: Switched `MapRenderer.fallbackWaypointStack` to lazy initialization across all versions so quitting from a mod-loading warning screen before `DataComponents` bind never throws `NullPointerException`.
- **NeoForge Metadata Compliance**: Updated `neoforge.mods.toml` to `side="BOTH"` across `1.21.1`–`26.3` for clean Dedicated Server dependency checks, and replaced deprecated `logoFile` with `iconFile` on `26.2`–`26.3`.
- **`SurfaceColorizer.MapVisualClassifier` Deadlock (All Loaders)**: Fixed a lock-order deadlock between the render thread (`MapVisualClassifier.clear()` on style/settings reload) and `SimpleMap-IO` (`byBlockId.computeIfAbsent(...)` during background `.mca` scanning) by resolving block IDs outside `ConcurrentHashMap` bin locks and clearing `byBlockId` after releasing `synchronized (this)`.
- **Responsive Custom Block Colors Screen (All Loaders)**: Made `BlockColorManagerScreen` and `BlockColorScreen` dynamically adapt row count, width, and registry ID truncation to windowed and high GUI-scale resolutions so footer controls never overflow off-screen.
- **[26.3] SDL3 Input, Unbound Hotkeys, Anvil Palette & Fabric Launch**: Replaced hardcoded GLFW mouse button indices with 1-based SDL3 `InputConstants.MOUSE_BUTTON_LEFT`/`MOUSE_BUTTON_RIGHT`, guarded `ClientGameEvents.drain(...)` with `KeyMapping.isUnbound()` so `Fn`/unknown scancodes never trigger unbound hotkeys, added DataVersion `5023` Anvil `block_states.palette` decoding (`StringTag` and lowercase `{id, properties}`) across `MapManager`, `CaveTextureManager`, and `SurfaceColorizer`, and added JDK 25 native-access/stack-shadow `vmArgs` to `26.3/fabric/build.gradle`.

### Changed
- **Smoother Minimap Scrolling (All Loaders)**: Updated minimap HUD rendering to use real frame `partialTick` interpolation instead of stepping at fixed 20 TPS ticks on `Fabric`, `Forge 1.20.1`, and `NeoForge 1.21.1`.
- **Smooth Fullscreen Map Zoom & Pan (All Loaders)**: Added cursor-anchored log-space smooth zoom (mouse wheel and zoom keys) and frame-synchronized, origin-anchored mouse dragging in `MapScreen` across all versions.
- **Fullscreen Map Responsiveness (1.20.1 & 1.21.1)**: Disabled retained fullscreen FBO in `FullscreenMapFramebufferRenderer` in favor of direct `MapRenderPlan` replay, eliminating stale blurry frames and layer-switching latency.
- **HUD Positioning & Settings Polish**: Added empty-space click to toggle clean HUD position-edit mode (hiding settings widgets so minimap/coords are never obstructed while dragging), added bidirectional 14px magnetic snapping between coordinates HUD and minimap dock in `MapConfigScreen`, removed obsolete STREAM mapping mode, and widened GPU memory budget throttles.

---

## [2.0.5] - 2026-11-23

### Fixed
- **Snow & Surface Covers ([#8](https://github.com/velorise2206/Simple-Map/issues/8))**: Snow layers (1–8 layers), wool/moss carpets, and rails now render properly on the map without artificial 1-block cliff shadows, and snow layers no longer trigger false underground roof detection.
- **Auto Night Mode**: Fixed inverted sky-brightness calculation in `MapRenderer` so daytime renders at full brightness while dusk/dawn transitions and night-time light glow work naturally.
- **The End & Nether Roof (AUTO Cave Mode)**: Fixed The End being treated as a cave dimension in AUTO mode, and allowed AUTO mode in The Nether to switch to Surface view when standing on top of the Nether roof (`Y >= 127`).
- **Mod Icon**: Added `logo.png` in shared resources and aligned `fabric.mod.json`, `mods.toml`, and `neoforge.mods.toml`, resolving the Mod Menu missing icon error on Fabric.
- **Remote Dimension Pin**: Viewing another dimension now displays its saved red X pin marker while keeping guideline dots and distance labels limited to the active dimension.

### Changed
- **Visual Polish**: Improved shallow 1-block water tint blending (e.g., Swamp dirt/clay), made clear glass/glass panes transparent to show blocks beneath, and added biome foliage tinting for lily pads.
- **Multi-Loader Architecture**: Consolidated `1.20.1` and `1.21.1` into shared `common/` modules with `PlatformBridge`, extracted `MapConfig`, split `MapScreen` into modular screens, and unified build/debug scripts in English.

### Optimized
- **VRAM & Render-Thread Stability**: Added centralized render-thread `GlTextureDeleter`, capped minimap FBO resolution to `<= 768x768` (4x less VRAM/fill-rate at 4x GUI scale), throttled far-zoom branch uploads to quarter-page milestones, skipped empty cave/daytime glow passes in `buildRenderPlan`, and reduced lock contention and per-page allocations.

---

## [2.0.4.1] - 2026-11-12

### Fixed
- **[Forge 1.20.1]** Fixed a critical Mixin crash (`InvalidInjectionException ... No refMap loaded`) triggered when opening the Server List, joining worlds, or launching alongside mods such as Simple Voice Chat ([#7](https://github.com/hungbbdzz/Simple-Map/issues/7)). The previous Forge 1.20.1 package omitted `simplemap.refmap.json` because Gradle restored `compileJava` from build cache after `clean`.
- **[Build System]** Disabled Gradle build caching on Forge `compileJava` so MixinGradle always generates `simplemap.refmap.json`, and added automated post-build refmap verification across `forge-1.20.1/build.gradle` and `build-all.bat`.

---

## [2.0.4] - 2026-11-08

### Fixed
- **[Forge & NeoForge]** Fixed a critical crash (`Registry Object not present`) occurring when crafting any item in certain multiplayer or connector environments ([#6](https://github.com/hungbbdzz/Simple-Map/issues/6)).
- **[Forge & NeoForge]** Added defensive registry checks across recipes (`CopyMapBookRecipe`, `MergeMapBooksRecipe`) and creative inventory tabs (`BuildCreativeModeTabContentsEvent`).
- **[Forge & NeoForge]** Added safe guard checks in `hasMapBookInInventory` to prevent registry lookups on unbound items.

### Changed
- **[All Loaders]** Separated Cave Map **AUTO** mode from **ON** mode:
  - In **AUTO** mode (Fair-Play Explorer), manual layer selection is restricted; the layer slider is locked and hidden to prevent above-ground X-ray inspection of subterranean bases or ores. The cave map dynamically activates only when the player physically ventures underground.
  - In **ON** mode, full manual layer slicing and slider controls remain freely accessible from anywhere.
  - Live configuration changes and server sync events now immediately trigger cache invalidation and UI state refreshes.

### Optimized
- **[Fabric]** Optimized crafting event performance by skipping client-side processing early, preventing unnecessary NBT tag copying on the render thread.

---

## [2.0.3] - 2026-11-02

### Added
- 1:1 9-slice vanilla frame style for minimap and full map UI.
- Smart screen & F3 minimap auto-visibility rules.
- 8-neighbor MCA chunk scanning validation to scrub bald boundary chunks and cleanly drain pending saves.

### Changed
- Refactored settings GUI layout to be fully responsive across all GUI scale factors without overlapping bottom buttons.
- Optimized surface LOD hierarchy traversal to maintain consistent 120+ FPS.

---

## [2.0.2] - 2026-10-28

### Fixed
- Restored true 64-segment circular minimap mesh rendering across all 4 loaders.
- Fixed viewport freeze and minimap render desync when panning at far zoom levels.

---

## [2.0.1] - 2026-10-15

### Added
- Complete multi-loader release suite: **Fabric 1.20.1**, **Fabric 1.21.1**, **Forge 1.20.1**, and **NeoForge 1.21.1**.
- Automatic cave layer mapping and outdoor transition scanner.
- Map Book exploration sync pipeline and merging mechanics.
- In-game coordinate link sharing in chat with one-click waypoint creation.
