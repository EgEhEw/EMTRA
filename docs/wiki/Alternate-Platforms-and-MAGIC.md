# Alternate Platforms and MAGIC

In high-frequency MTR networks, shared stations often back up when a delayed train occupies a scheduled platform while an adjacent platform sits empty. EMTRA resolves this by dynamically diverting approaching trains onto available alternate platforms.

## Setting Up Alternate Platforms

1. Build the station with multiple platforms reachable from the approaching turnout or crossover.
2. Open the MTR route/station stop configuration and add one or more alternate platforms for the stop.
3. Regenerate depot paths after modifying platform assignments so the rail graph includes all valid branches.

### How Dynamic Diversion Works

- **4-Node Lookahead Horizon**: Approaching trains inspect at least four nodes ahead in the rail graph, ignoring already-passed and current platform boundaries to evaluate downstream occupancy accurately.
- **Live Occupancy and Signal Awareness**: Trains check both real-time vehicle positions and signal block reservations. If the primary platform or throat switch is blocked, the train recalculates its route onto an unobstructed alternate platform.
- **Phantom Braking Prevention**: Signal checking is clamped to the platform stopping point when entering a clear platform, preventing false emergency stops caused by trains departing adjacent platforms or clearing exit crossovers.
- **Accurate PIDS Arrivals**: PIDS arrival filtering preserves results for other platforms and sidings and applies the display row limit only after each approaching train's actual platform is resolved.
- **Singleplayer Pause Safety**: Pausing singleplayer (including `F3+Esc`) freezes vehicle movement cleanly and prevents trains from overlapping inside turnouts or alternate platforms upon resuming or reloading saves.

## Coexistence with MAGIC MTR

When MAGIC MTR (1.5.1 or 1.6.0) is installed alongside EMTRA, both mods offer alternate platform routing. EMTRA provides a unified selector so the two systems never fight over the same train.

- **Client / Singleplayer**: Open **Mods > EMTRA > Config** and select the active **Alternate platform system**.
- **Dedicated Server**: Set `alternatePlatformSystem=EMTRA` or `alternatePlatformSystem=MAGIC` in `config/emtra-common.properties`, then restart the server. In multiplayer, the server's setting governs all trains and arrival boards.

| Setting | Behavior |
| --- | --- |
| `EMTRA` (default) | EMTRA handles diversion and arrival filtering while reading MAGIC's alternate platform menu, saved selections, global toggles, and per-route settings. Compatible with MAGIC flexible timetables (skipped platforms and inserted stops retain their original dwell times). Regenerate depot paths after editing selections. |
| `MAGIC` | Hands alternate platform routing and arrival filtering back to MAGIC. Enable `alternative_platforms_enabled` in MAGIC's configuration to use MAGIC's routing engine. |

Without MAGIC installed, EMTRA uses its own built-in platform selection menu and storage.
