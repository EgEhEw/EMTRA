# EMTRA (EgEhEs MTR Addon)

<p align="left">
  <a href="https://github.com/EgEhEw/EMTRA/releases"><img src="https://img.shields.io/github/v/release/EgEhEw/EMTRA?include_prereleases&style=for-the-badge&label=Release&color=2b6cb0" alt="Release"></a>
  <img src="https://img.shields.io/badge/Forge-1.20.1%20%7C%201.20.4-e27d28?style=for-the-badge&logo=curseforge&logoColor=white" alt="Forge 1.20.1 and 1.20.4">
  <img src="https://img.shields.io/badge/Fabric-1.20.1%20%7C%201.20.4-dbd0b4?style=for-the-badge&labelColor=38342a" alt="Fabric 1.20.1 and 1.20.4">
  <img src="https://img.shields.io/badge/Minecraft-1.20.1%20%7C%201.20.4-62b47a?style=for-the-badge&logo=minecraft&logoColor=white" alt="Minecraft 1.20.1 and 1.20.4">
  <img src="https://img.shields.io/badge/MTR-4.0.5%2B-1f4e79?style=for-the-badge" alt="MTR 4.0.5+">
  <img src="https://img.shields.io/badge/Java-17-ed8b00?style=for-the-badge&logo=openjdk&logoColor=white" alt="Java 17">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-4a5568?style=for-the-badge" alt="MIT License"></a>
</p>

EMTRA is a multi-loader expansion and engineering suite for **Minecraft Transit Railway (MTR 4.x)** on **Minecraft 1.20.1** and **1.20.4** (Forge and Fabric). It extends MTR with dynamic alternate platform routing, optional Create-style block and chain signaling with ATO transitions, configurable onboard passenger information displays, acoustic cabin muffling and tunnel sound propagation, articulated vehicle sway physics, and low-level rendering optimizations designed for dense transit worlds.

---

## Documentation and Tutorials

Full step-by-step guides, configuration references, JSON schemas, and scripting manuals live in the **EMTRA Wiki**:

| Guide | Topics Covered |
| --- | --- |
| [Wiki Home](docs/wiki/Home.md) | Complete documentation index and quick links |
| [Getting Started](docs/wiki/Getting-Started.md) | Installation on Forge and Fabric, multiplayer requirements, config locations |
| [Alternate Platforms and MAGIC](docs/wiki/Alternate-Platforms-and-MAGIC.md) | Dynamic platform diversion, PIDS arrival filtering, MAGIC 1.5.1/1.6.0 bridge |
| [Create-Style Signaling and ATO](docs/wiki/Create-Style-Signaling-and-ATO.md) | Entry, Chain, and ATO signal boxes, lamp customization, MAGIC 1.6.1 heads, custom models |
| [Passenger Information](docs/wiki/Passenger-Information.md) | Route maps, multimedia playlists, multi-select screen editing, posters, depot presets |
| [Passenger Scripts](docs/wiki/Passenger-Scripts.md) | Sandboxed JavaScript display API, live trip data, JCM trusted script permissions |
| [Audio and Cabin Acoustics](docs/wiki/Audio-and-Cabin-Acoustics.md) | BVE loop smoothing, air-path tunnel occlusion, Sound Physics Remastered, cabin muffler |
| [Performance, Rendering and Sway](docs/wiki/Performance-Rendering-and-Sway.md) | Render optimizations, instancing, door caches, model subdivision, Advanced SWAY, JCM API |
| [Building and Testing](docs/wiki/Building-and-Testing.md) | Building all 4 JAR targets, headless regression suite, offline Forge packaging |

Turkish guides and pack templates:

- [Turkce Yolcu Bilgilendirme Kilavuzu (TR)](docs/passenger-information.tr.md)
- [Turkce Ekran Betikleri Kilavuzu (TR)](docs/passenger-scripts.tr.md)
- [Resource Pack Template](examples/passenger-pack/README.md)

---

## Architecture Overview

### Dynamic Platform Routing and Traffic Control

Busy stations with shared trunk lines or high frequencies frequently stall when trains queue behind an occupied primary platform. EMTRA lets operators assign alternate platforms per stop and evaluates live track reservations, signal states, and real-time vehicle positions across a lookahead horizon of at least four rail nodes. When a primary platform or throat switch is blocked, approaching trains dynamically divert to an available alternate platform while PIDS arrival boards update to reflect the actual stopping platform. Signal clamping at platform stopping points prevents phantom emergency braking triggered by departing trains on adjacent tracks, and singleplayer pause handling keeps vehicles synchronized across pause/resume cycles.

### Create-Style Block Signaling and ATO

EMTRA includes an optional, runtime-toggleable signaling engine modeled after Create's train signaling:

- **Block Signals (`ENTRY_SIGNAL`)**: Protect fixed track sections between signal boundaries.
- **Chain Signals (`CROSS_SIGNAL`)**: Inspect exit signals across junctions and crossovers, reporting Clear, Caution (yellow), or Occupied states to prevent trains from blocking switches.
- **ATO Transition (`ATO_SIGNAL`)**: Allows trains to transition into MTR-style moving-block operation until encountering the next facing fixed-block signal ahead.
- **Signal Heads and Protection**: Works with vanilla MTR 2-, 3-, and 4-aspect signal heads, supports custom per-aspect lamp mappings via the MTR brush, integrates natively with MAGIC 1.6.1 heads (PT4, DE Main/Block/Distant), supports community Blockbench/OBJ signal models, and prompts before altering existing worlds that already contain vanilla MTR signals.

### Onboard Passenger Information (1.5.0)

Accessible directly from MTR's siding editor (**Passenger Information**), every depot can configure three interior display systems:

- **Route Maps**: Automatic, Manual (up to 4 routes), PNG, or Off modes across Paper, Digital, and Scripted panel layouts, with transfer indicators, line badges, direction reversal, and live journey progress.
- **Multimedia Displays**: Simulated Linux (systemd-boot or GRUB with SDDM), Windows XP, and Windows 10 boot sequences, multi-pack GIF playlists, and live sandboxed JavaScript overlays. The screen selector supports individual screens, whole-car selection, and **multi-select editing across multiple screens and cars** simultaneously, with live Blockbench and OBJ cabin previews.
- **Posters and Presets**: Size-grouped or per-panel poster assignments with Fit, Stretch, and Crop sizing, non-repeating randomizer pools, and reusable client-local depot presets stored in `config/emtra/passenger-presets/`.

### Audio, Acoustics and Cabin Muffling

EMTRA repairs several client-side MTR audio artifacts and adds physical sound propagation:

- Smooths BVE motor/run/flange loop volume and pitch to eliminate frame-flicker clicks, caps runaway loop ranges, deduplicates one-shot sounds, and anchors sound sources to the actual car body position instead of snapping to rail block corners.
- Propagates vehicle audio along open air paths through tunnels, stations, and stairwells so trains behind bends or walls are heard from the opening direction, while smoothing Sound Physics Remastered filter transitions.
- Applies a configurable interior cabin muffler (enabled by default) that responds to boarding, alighting, and door movement, with optional per-siding and per-sound overrides.

### Rendering, Performance and Vehicle Physics

Designed for large worlds with heavy train counts and add-on stacks (MSD, JCM, FangSu, Metropolis, Oculus/Iris, Embeddium):

- **Instanced Geometry and Caching**: Collapses repeated opaque MTR model draws into OpenGL 4.2+ `glDrawElementsInstancedBaseInstance` batches with cached instanced VAOs and ring-buffered zero-copy uploads; caches rail curves, MSD catenaries, lift models, per-frame `StoredMatrixTransformations` matrices, and doorway platform scans (including full bounding-box caching when FangSu replaces MTR's door scan).
- **Shader and Distance Quality**: Optional one-block model face subdivision prevents long vehicle roofs from self-shadowing under shader packs; railway signs and station names render cleanly past vanilla block entity distances with separated depth layers; exact nanosecond frame timing and high-precision half-turn rotations remove high-FPS train stutter and pitch snapping.
- **Vehicle Motion and Articulation**: Optional **Advanced SWAY** replaces stock oscillation with speed-coupled horizontal/vertical sway, brake pitch, and stop settling; automatically splits Jacobs bogie articulation parts (`artic*`) and supports `emtraBogieAttachment` trim models plus an optional JCM `VehicleSuspension` scripting API.
- **Multiplayer Rider Fixes**: Animates passengers inside moving cars from car-local movement with smooth `tickDelta` interpolation and vanilla seated poses for both local and remote players.

---

## Supported Platforms and Integrations

| Target | Loader | Requirement |
| --- | --- | --- |
| Minecraft 1.20.1 | Forge 47.3+ / Fabric Loader 0.15.11+ | MTR 4.0.5+, Java 17 |
| Minecraft 1.20.4 | Forge 49.0+ / Fabric Loader 0.15.11+ | MTR 4.0.5+, Java 17 |

Optional integrations are detected automatically when installed:

- **MAGIC MTR** (1.5.1 / 1.6.0 alternate platform provider bridge; 1.6.1 native signal head meshes)
- **Joban Client Mod (JCM)** (PIDS/text batching, `VehicleSuspension` API, optional Rhino trusted script mode)
- **FangSu** (full doorway box caching, rolled rail scan support, lift cache compatibility)
- **MTR Station Decoration (MSD)** (catenary geometry caching)
- **Metropolis** (platform door scan caching)
- **Sound Physics Remastered** (moving-sound filter smoothing)

---

## Quick Installation

1. Install **Minecraft Transit Railway (MTR 4.0.5+)** for your Minecraft version and loader.
2. Download the matching `EMTRA-<loader>-<version>+<mc>.jar` from [Releases](https://github.com/EgEhEw/EMTRA/releases) and place it in your `mods/` directory.
3. For multiplayer servers, install EMTRA on **both the server and all clients**.
4. Configure client options in game via **Mods > EMTRA > Config** (Forge) or **Mod Menu** (Fabric), or edit `config/emtra-client.properties` and `config/emtra-common.properties`.

For detailed setup instructions, see [Getting Started](docs/wiki/Getting-Started.md).

---

## Building from Source

Requires **JDK 17**:

```bash
# Build all four loader/version variants into build/release/
./build_all.sh

# Run headless regression and bytecode compatibility checks
python3 tests/run_checks.py
```

See [Building and Testing](docs/wiki/Building-and-Testing.md) for individual Gradle targets, FangSu/MAGIC bytecode verification flags, and offline Forge builds.

---

## License

EMTRA is released under the [MIT License](LICENSE).
