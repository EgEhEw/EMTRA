# Passenger Information

EMTRA 1.5.0 introduces depot-configurable interior displays for MTR trains: route diagrams, multimedia LCD screens, and cabin posters.

For the Turkish guide with full JSON examples, see [Turkce Yolcu Bilgilendirme Kilavuzu](../passenger-information.tr.md). For media folder structure, see [Resource Pack Template](../../examples/passenger-pack/README.md).

## Opening the Editor

1. Enable a vehicle resource pack that declares EMTRA display surfaces (`assets/mtr/emtra/*_surfaces.json`).
2. If you want custom GIFs, posters, wallpapers, or scripts, add them to a resource pack and press **F3+T** to reload. In multiplayer, all clients need the same resource packs.
3. Open the MTR Dashboard, select a depot, open a siding's speed/acceleration editor, and click **Passenger Information** (or **Passengers** / **PIS** on narrow windows).
4. All edits remain staged until you press **Save**, which updates the entire depot.

## Route Map Tab

| Mode | Description |
| --- | --- |
| **Automatic** | Follows the train's active service automatically. Paper panels show the depot's first route before departure; Digital panels power on at dispatch and can show live journey progress. |
| **Manual** | Uses MTR's dual list to select up to 4 routes. Includes **Switch direction** for single reversed-direction routes and **Rotate line order** for multi-route diagrams. |
| **PNG** | Displays a static PNG from `route_maps/custom/` with **Fit**, **Stretch**, or **Crop** resizing. **Fit** preserves the vehicle's blank panel texture in the margins. |
| **Off** | Disables route map drawing. |

Panel layout options:

- **Panel**: Cycles between **Paper** (ambient cabin lighting on the vehicle's blank panel texture), **Digital** (emissive screen with optional **Progress** dimming for passed stops), and **Scripted** (runs a wide route script from `route_maps/scripts/`).
- **Formatting**: Configure **Direction** (Left/Right), **Transfers**, **Badge** (Circle, Capsule, Off), **Labels** (Alternate, Above, Below), and **Font** scale (60% to 140%).
- Opposite directions with the same line number and reversed station order automatically merge into a single clean path; branches and separate station platforms remain aligned cleanly.

The current route map is previewed below the controls. **Preview** opens the larger view.

## Multimedia Tab

### Power, Boot, and Display Settings

- Toggle **Display** and **Boot**, and adjust **Boot time** (5 to 60 s) and **Brightness** (10% to 100%).
- **System** selects the simulated OS boot sequence:
  - **Linux**: Choose **systemd-boot** or **GRUB**, followed by kernel logs and SDDM (Plasma X11) with customizable **SDDM wallpaper** (`multimedia/wallpapers/`).
  - **Windows XP**: Animated loading bar.
  - **Windows 10**: Spinning dots with an optional **Activation watermark** toggle.
- After login, playlists start following a 3-second delay (with a 200 ms black transition between GIFs; a single GIF loops continuously). If both playlist and script are empty, the login screen stays displayed.

### Single and Multi-Select Screen Editing

Open **Multimedia > Screens** to assign content across individual screens or groups of screens:

- **All screens**: Clears individual screen selections and edits the shared depot default.
- **Selecting Multiple Screens**: Click any screen button (`Left 01`, `Right 01`, etc.) to toggle `[x]` selection. You can select 2, 3, 4, or any number of screens at once.
- **Selecting Across Cars**: Use `<` / `>` or the mouse wheel to switch between cars while keeping your current selection intact. Click the center **`Car N`** button to toggle-select every screen on that car in one click.
- **Applying Edits**: Click **GIF playlist** or **Script** to apply changes to all selected screens simultaneously.
  - In the GIF gallery, items present on all selected screens show a green order badge (`1`, `2`, ...); items present on only some selected screens show an amber `~` badge. Clicking a partial or unselected GIF adds it to all selected screens; clicking a GIF already on all selected screens removes it from all of them.
  - Screens sharing the exact same playlist and script automatically share a single playback texture at runtime with no extra GPU overhead.
- **Resetting**: Click **Use shared content** to clear custom overrides on all selected screens, or switch to **All screens > Reset overrides > Confirm reset** to clear every override in the depot.
- **Cabin Preview**: The right panel renders a live preview inside compatible Blockbench and OBJ cabin frames.

## Posters Tab

- **Size Groups** show an in-car preview for each frame size. A green check means every panel has an image. Amber ~ means some panels are empty. Click a card to assign one PNG to every matching frame on the train, or click **Individual** to select panels across multiple cars. Click the car name to toggle the entire car. Open **Select PNG**, choose a pack and pick a thumbnail. Each panel uses its own dimensions.
- **Resizing**: Choose **Fit** (default, keeps original frame texture in margins), **Stretch**, or **Crop** via **Resize all** or per-group/per-panel **Resize**.
- **Randomization**: Configure **Image pool** to choose eligible PNGs, then click **Randomize all** and **Save**. The shuffle draws every eligible image once before repeating and preserves sizing settings.

## General Tab and Depot Presets

- Toggle **Passenger info** globally for the depot.
- Enter a name and click **Save preset** (click twice to overwrite an existing name) to store a reusable JSON snapshot under `config/emtra/passenger-presets/`.
- Click **Load preset** in any depot to stage the saved settings, verify in **Preview**, and click **Save** to apply.

## Vehicle Pack Surface Manifest Format

Vehicle packs register display surfaces via version 1 JSON manifests at `assets/mtr/emtra/*_surfaces.json`. The first Blockbench model must define separate `NORMAL` content groups named `LINEDEST`, `PINFO`, `SFRAME`, or `SFRAME_TRAILER` with a single zero-offset position each. Each poster record provides a unique `id`, `group`, `face`, `sizePx`, `atlasXYWH` (in texture pixels), and passenger-facing `cornersTL_TR_BR_BL` (in Blockbench units, 16 per block).
