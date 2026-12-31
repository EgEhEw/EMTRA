# Passenger Scripts

EMTRA supports JavaScript-driven overlays for both multimedia screens (`640 x 360`) and wide route maps (`1440 x 160`).

For the Turkish scripting reference, see [Turkce Ekran Betikleri Kilavuzu](../passenger-scripts.tr.md). Three working examples are included in [examples/passenger-pack](../../examples/passenger-pack/).

## Resource Pack Paths

Place UTF-8 `.js` files (maximum 32 KiB) inside an active resource pack and reload with **F3+T**:

| Surface | Example Path | Canvas Size |
| --- | --- | --- |
| Multimedia screen | `assets/emtra/multimedia/scripts/next_station.js` | `640 x 360` |
| GIF banner overlay | `assets/emtra/multimedia/scripts/route_banner.js` | `640 x 360` |
| Wide route map | `assets/emtra/route_maps/scripts/line_stops.js` | `1440 x 160` |

Depots store only the resource identifier; every client in multiplayer must enable the same resource pack to render the script.

## Assigning Scripts

- **Multimedia**: Open **Passenger Information > Multimedia > Screens**, select **All screens**, one screen, or multiple screens across cars, then click **Script**.
- **Route Map**: Open **Passenger Information > Route Map**, choose **Automatic** or **Manual**, set **Panel** to **Scripted**, and choose **Select route script**. Transparent areas reveal the underlying map.

## Writing a Sandboxed Script

Every script defines a single `function render(screen, trip)` entry point with those exact parameter names. Coordinates start at the top-left `(0, 0)`; text `y` is the text baseline.

```js
function render(screen, trip) {
    screen.rect(0, screen.tween(360, 264, 450), 640, 96, "#ed102436")
    if (trip.doorsOpen) {
        screen.text(trip.station, 24, 319, 32, "#ffffff")
    } else {
        screen.text(trip.nextStop, 24, 319, 32, "#ffffff")
    }
}
```

### Drawing Commands

| Command | Behavior |
| --- | --- |
| `screen.rect(x, y, w, h, color)` | Fills a rectangle. |
| `screen.circle(x, y, radius, color)` | Draws a filled circle centered at `(x, y)`. |
| `screen.text(value, x, y, size, color)` | Draws up to 128 characters, font size 8 to 96. |
| `screen.stops(x, y, width, size, color)` | Renders the route's stops and line color on wide route displays (up to 24 stops around the active stop). |
| `screen.tween(from, to, ms)` | Substitutes for any numeric argument, easing smoothly from `from` to `to` over `ms` milliseconds (up to 10,000 ms). |

Colors accept `"#RRGGBB"`, `"#AARRGGBB"`, or `trip.color`. The local sandbox permits up to 64 commands and 4 nested conditionals (`if (trip.doorsOpen)`, `if (trip.terminating)`, `if (trip.nextStop)` with optional `!` and `else`).

### Live Trip Data (`trip`)

| Field | Description |
| --- | --- |
| `trip.route`, `trip.destination`, `trip.color` | Active line number, destination, and hex color |
| `trip.station`, `trip.nextStop`, `trip.followingStop` | Target stop, passenger-facing next stop, and following stop |
| `trip.doorsOpen`, `trip.terminating` | Door open flag and terminus flag |
| `trip.stops`, `trip.stopIndex` | Full stop list and zero-based target index (`-1` if unmatched) |

Animations update at up to 20 FPS and reset when trip data changes; static frames are cached. Digital screens and scripts skip updates when the car center is beyond 64 blocks or more than 18 blocks behind the camera.

## Sandbox Security and JCM Trusted Mode

**Mods > EMTRA > Config > General > Passenger displays > Disable script sandbox** applies to all multimedia and route scripts on this client. The switch defaults to **Off** and returns to **Off** on resource reload. While it is off, the sandbox protects all display scripts.

With the sandbox enabled, scripts can read MTR trip fields. The five supported names are `mods.mtr`, `mods.msd`, `mods.jcm`, `mods.fangsu` and `mods.magic`. Use `if (mods.magic.loaded)` to test availability and `mods.magic.version` as a text value. The parser rejects other mod names and fields. No Java objects, files or network access are exposed.

Turning the switch **On** disables the sandbox after local confirmation and requires JCM. **All display scripts from every active pack gain full Java access**, including files and networking. Review every pack first. Depots and presets cannot disable the sandbox.
