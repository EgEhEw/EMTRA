# Audio and Cabin Acoustics

EMTRA addresses several long-standing MTR audio artifacts and introduces physical tunnel occlusion and cabin muffling.

## Always-On Client Audio Fixes

The following improvements run automatically on the client without configuration:

- **Smooth BVE Loop Updates**: Motor, run, flange, and noise loops glide smoothly between volume and pitch changes instead of stopping and restarting when frame-to-frame motor output flickers.
- **Audible Range Cap**: Loop volume is capped at `1.0` so vehicle packs with high `MotorVolumeMultiply` values respect their `sounds.json` attenuation range instead of being heard hundreds of blocks away.
- **One-Shot Deduplication**: Scheduled one-shot audio events play once per event rather than repeating per scheduled sound instance.
- **Exact Car Positioning**: Looping vehicle sounds originate at the actual car body position (1.5 blocks above the rail) instead of snapping block-by-block to rail corners.
- **Off-Screen Audio Continuity**: Cars hidden behind bends or walls keep updating their audio while inside hearing range instead of freezing at their last volume and position.
- **Air-Path Tunnel Occlusion**: Unobstructed cars sound unchanged; trains behind platform walls, tunnel bends, or stairwells propagate through open air paths, arriving from the opening direction attenuated by detour distance. Solid ground blocks audio completely while thin 1 to 2 block walls transmit reduced volume.
- **Sound Physics Remastered Smoothing**: Direct and reverb filters on moving vehicle sounds glide smoothly over roughly 0.12 s instead of stepping abruptly near walls and platforms.

## Cabin Muffling

When riding inside a train, EMTRA applies an acoustic low-pass and volume filter to exterior sounds and selected vehicle sounds, opening smoothly as doors open and close.

Editable via **Mods > EMTRA > Config** or `config/emtra-client.properties`:

| Option | Default | Description |
| --- | --- | --- |
| `trainMuffle` | `true` | Enables cabin muffling while riding a vehicle. |
| `trainMuffleStrength` | `100` | Live strength for vehicles without Advanced Muffler. At 0% cabin muffling is off. At 100% the full configured effect applies. |
| `trainMuffleVolume` | `55` | Remaining exterior volume at full muffle (percent). |
| `trainMuffleTreble` | `10` | Remaining high-frequency energy at full muffle (percent; lower sounds more muffled). |
| `trainMuffleDoorOpen` | `75` | Percentage of the muffle removed when doors are fully open. |
| `trainMuffleFadeMs` | `700` | Fade duration when boarding or alighting (milliseconds). |
| `trainMuffleDoorFadeMs` | `250` | Smoothing time while following door movement (milliseconds). |

### Per-Siding and Per-Sound Muffler Overrides

New sidings start with **Advanced Muffler** off and follow the client settings above. Enable it in the MTR siding editor to use an independent profile. The global switch and all global muffling values then have no effect on vehicles from that siding.

**Muffle strength** adjusts the overall effect from 0% to 100%. The **Motor** row controls all detected motor sounds together. For older profiles with different motor levels, the row shows the first motor's level and the original levels remain intact until you change the motor control or reset the profile. Other sounds keep their own controls.

## Audio Debugging

Enable `soundDebug` under the **Debugging** tab (off by default) to log live vehicle sound and OpenAL filter diagnostics once per second to `logs/emtra-sound.log`.
