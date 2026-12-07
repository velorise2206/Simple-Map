# Velorise Simple Map

<p align="center">
  <a href="https://modrinth.com/mod/velorise-simple-map"><img src="https://img.shields.io/badge/Modrinth-Download-00af5c?style=for-the-badge&logo=modrinth&logoColor=white" alt="Modrinth" /></a>
  <a href="https://www.curseforge.com/minecraft/mc-mods/velorise-simple-map"><img src="https://img.shields.io/badge/CurseForge-Download-f16436?style=for-the-badge&logo=curseforge&logoColor=white" alt="CurseForge" /></a>
  <a href="https://github.com/velorise2206/Simple-Map/issues"><img src="https://img.shields.io/github/issues/velorise2206/Simple-Map?style=for-the-badge&logo=github&logoColor=white" alt="Issues" /></a>
  <a href="https://github.com/sponsors/velorise2206"><img src="https://img.shields.io/badge/Sponsor-GitHub_Sponsors-ea4aaa?style=for-the-badge&logo=githubsponsors&logoColor=white" alt="Sponsor" /></a>
</p>

<p align="center">
  <img src="https://img.shields.io/github/v/tag/velorise2206/Simple-Map?label=Release&color=brightgreen" alt="Latest Release" />
  <img src="https://img.shields.io/badge/Minecraft-1.20.1%20%E2%80%A2%201.21.1%20%E2%80%A2%201.21.11%20%E2%80%A2%2026.1%E2%80%9326.3-blue" alt="Minecraft Versions" />
  <img src="https://img.shields.io/badge/Loaders-Fabric%20%7C%20NeoForge%20%7C%20Forge%20%7C%20Paper-orange" alt="Loaders" />
</p>

> Lightweight, vanilla-friendly **Minimap**, **Fullscreen World Map**, **3D Cave Mapper**, **HUD Waypoints**, and **Map Book Sharing** — works client-side on any server, with optional server-side Map Books and a Paper companion plugin.

---

## Supported Editions (Stonecutter Workspace)

Shared mod sources live in [`src/`](src/) and compile into 12 version/loader targets under [`versions/`](versions/), alongside the standalone [`paper/`](paper/) server plugin:


| Tier          | Minecraft                | Loaders                         | Java |
| :-------------- | :------------------------- | :-------------------------------- | :----: |
| Modern        | `26.1.2`, `26.2`, `26.3` | Fabric, NeoForge                |  25  |
| Mid           | `1.21.1`, `1.21.11`      | Fabric, NeoForge                |  21  |
| Legacy        | `1.20.1`                 | Fabric, Forge                   |  17  |
| Server Plugin | `1.20+`                  | Paper / Spigot / Purpur / Folia |  17  |

---

## Features

- **Minimap & Fullscreen World Map**: Cursor-anchored smooth zoom/pan, Go-To Coordinates (`X Z` / `X Y Z`), circle or square frames, HUD **Biome** and **Game Time** (`24h` / `12h` / `Day+24h`), multiple terrain/color styles, automatic `F3+T` resource pack color reload, and custom per-block color overrides.
- **Underground & Cave View**: Fair-play `AUTO` cave mode (activates only underground), manual Y-layer slicing with inline Y input, singleplayer `.scvr` / `.scbr` / `.scdat` LZ4 disk caches, and offline `.mca` world backfill.
- **Waypoints & Map Tools**: Waypoint groups/sets, HUD Waypoints (`Off` / `Locator Bar` / `In-World`), red `X` pins, clickable chat coordinates, customizable teleport command template, **PNG Map Export** (`Selection` / `Current View` / `Full Map`), and cycling **Chunk / Slime Chunk** grid overlay.
- **Map Books & Paper Plugin**: Craftable Map Books (`Book + Compass + Map`) for sharing explored territory in Singleplayer or modded servers, plus [`simple-map-paper`](paper/) (`/simplemap cave|nether|reload`, `simplemap.cave.bypass`) for plugin servers.

---

## Default Keybinds


| Key       | Action                      |
| :---------- | :---------------------------- |
| `M`       | Open / Close Fullscreen Map |
| `U`       | Open Waypoint Manager       |
| `N`       | Show / Hide Minimap         |
| `L`       | Toggle North Lock           |
| `=` / `-` | Zoom In / Zoom Out          |

_(Additional actions are unbound by default in Controls. Debug launches also bind `F8` Telemetry HUD, `F9` CSV Recorder, and `F10` Mark Debug Issue.)_

---

## Building & Running

Requires **JDK 25** (plus Gradle Java toolchains for **JDK 21 / 17** on older ports).

```bat
:: Build all 12 mod ports -> ..\mods\simplemap\
build-all.bat

:: Build the Paper companion plugin -> ..\mods\simplemap\
build-paper.bat

:: Build a single target or launch interactive Normal / Debug client menu (1-24)
gradlew.bat :26.3:build
run.bat
```

---

## Links & Policy

- **Changelog**: [`CHANGELOG.md`](CHANGELOG.md)
- **Issues & Feedback**: [GitHub Issue Tracker](https://github.com/velorise2206/Simple-Map/issues)
- **Modpacks**: Allowed freely on Modrinth, CurseForge, and third-party launchers.
- **Development Note**: Built with AI-assisted coding and porting support; all releases are reviewed and tested in-game by the author.
- **License**: [MIT](LICENSE)
