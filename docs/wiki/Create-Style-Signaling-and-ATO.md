# Create-Style Signaling and ATO

EMTRA adds an optional Create-style signaling engine to MTR 4.x. It can be toggled per world at runtime without restarting Minecraft.

## Enabling and World Protection

- **New Worlds**: Controlled by the global signaling setting in **Mods > EMTRA > Config** or toggled live with `/emtra signals`.
- **Existing Worlds with Vanilla MTR Signals**: When loading a world that already uses vanilla MTR signals, EMTRA displays a confirmation dialog asking whether to use **EMTRA** signaling or keep **MTR** signaling for that world. Worlds without vanilla MTR signals do not trigger this prompt.
- **Overlay Toggle**: Holding an EMTRA Signal Box or rail/signal tools highlights colored signal blocks directly above the rails (raised slightly so track covers do not hide them). Toggle this in client config via `signalBlockOverlay` (default `true`).

## Placing and Linking a Signal Box

1. Take the **EMTRA Signal Box** block from the EMTRA creative tab.
2. Right-click a rail node (or mid-track rail segment) to select the target rail boundary, then place the Signal Box block nearby.
3. Holding the Signal Box highlights its linked rail node so boundaries remain easy to locate.
4. Mount a standard MTR signal head directly on top of the Signal Box, or link nearby signal heads to it.

## Signal Modes

Use the **MTR Brush** with **Shift + Right-Click** on a Signal Box to cycle through its three operating modes:

| Mode | Purpose | Behavior |
| --- | --- | --- |
| **Block Signal (`ENTRY_SIGNAL`)** | Standard fixed-block spacing | Green when the block immediately ahead is clear; Red when occupied or reserved. |
| **Chain Signal (`CROSS_SIGNAL`)** | Junctions, crossovers, and station throats | Inspects exit signals beyond the junction block. Shows Green when all exits are clear, Yellow (Caution) when at least one exit is clear and another is occupied, and Red when the junction itself or every exit is blocked. |
| **ATO Transition (`ATO_SIGNAL`)** | Moving-block transition | Drawn with a dashed/notched overlay line along the track. Trains passing this boundary switch to MTR-style moving-block spacing until reaching the next facing fixed-block signal ahead. Still obeys redstone forced-red inputs. |

Hovering over a placed Signal Box with the **MTR Brush** flashes its active direction indicator along the rail.

## Customizing Signal Lamp Aspects

Right-click a mounted or linked signal head (or Signal Box) with the **MTR Brush** to open the lamp configuration screen:

- Configure exactly which lamps light up (or flash) for each signal state (Clear, Caution, Occupied, etc.).
- EMTRA detects the clicked head model automatically and adapts saved box settings to 2-, 3-, and 4-aspect MTR heads.
- **MAGIC 1.6.1 Native Heads**: When MAGIC 1.6.1 is installed, `PT4`, `PT4 Head`, `DE Main`, `DE Block`, and `DE Distant` use their native lamp meshes with fixed positions and red, green, yellow, and white textures (imported blue aspects map to white).

## Community Signal Models

The built-in Signal Box model list defaults to an empty/bare box so standard MTR or MAGIC heads can sit directly on top, while remaining extensible for resource packs supplying custom Blockbench or OBJ signal head models.
