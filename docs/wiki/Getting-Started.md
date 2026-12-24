# Getting Started

## Requirements

- **Minecraft**: 1.20.1 or 1.20.4
- **Mod Loader**:
  - Forge 47.3.0+ (1.20.1) or Forge 49.0.38+ (1.20.4)
  - Fabric Loader 0.15.11+ with Fabric API (and optionally Mod Menu for the in-game config button)
- **Required Dependency**: Minecraft Transit Railway (MTR) 4.0.5 or newer
- **Runtime**: Java 17

## Installation

1. Download the release JAR matching your loader and Minecraft version from the GitHub Releases page:
   - `EMTRA-forge-<version>+1.20.1.jar`
   - `EMTRA-fabric-<version>+1.20.1.jar`
   - `EMTRA-forge-<version>+1.20.4.jar`
   - `EMTRA-fabric-<version>+1.20.4.jar`
2. Place the JAR in your Minecraft instance's `mods/` directory alongside MTR.
3. Launch the game. Default configuration files are created automatically on first startup.

### Multiplayer Servers

EMTRA must be installed on **both the server and every connecting client**. Server-side settings (such as alternate platform provider selection and world signaling mode) are authoritative and synchronized to clients.

## Accessing Configuration

- **In-Game (Forge)**: Open **Mods > EMTRA > Config** (or use the EMTRA shortcut inside MTR's config screen).
- **In-Game (Fabric)**: Open **Mod Menu > EMTRA > Configure**.
- **Configuration Files**:
  - `config/emtra-client.properties` — Client-side rendering, audio, muffler, sway, and debug toggles. Changes made in the config screen apply immediately (except `subdivideModels`, which requires `F3+T`).
  - `config/emtra-common.properties` — Shared/server settings such as `alternatePlatformSystem` and default signaling mode.
  - `config/emtra/passenger-presets/` — Client-local JSON presets for onboard passenger displays.

## Next Steps

- To reduce station bottlenecks with dynamic routing, continue to [Alternate Platforms and MAGIC](Alternate-Platforms-and-MAGIC.md).
- To build fixed-block, chain, and ATO signaling networks, see [Create-Style Signaling and ATO](Create-Style-Signaling-and-ATO.md).
- To set up onboard route maps, GIF screens, and posters, see [Passenger Information](Passenger-Information.md).
