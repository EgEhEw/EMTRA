# Performance, Rendering and Sway

EMTRA includes a client-side optimization pipeline for MTR 4.x alongside articulated sway physics and shader compatibility fixes. All options live in `config/emtra-client.properties` and **Mods > EMTRA > Config** (Forge) or **Mod Menu** (Fabric).

## Render Optimizations (`renderOptimizations`, default `true`)

A single switch controls EMTRA's rendering and simulation caches without altering visible culling rules:

- **Instanced Model Rendering (`MtrInstancer`)**: Collapses repeated opaque MTR model draws sharing geometry into instanced draws. On OpenGL 4.2+ GPUs, EMTRA caches dedicated instanced VAOs per `(VertexArray, Layout, RingSlice)` and streams instance matrices through an 8-slice ring buffer using `glMapBufferRange(GL_MAP_UNSYNCHRONIZED_BIT)` and `glDrawElementsInstancedBaseInstance`, eliminating per-draw VAO attribute state churn. Translucent batches and unsupported shader configurations fall back to MTR automatically.
- **Rail and Catenary Caches**: Caches static rail geometry and MSD catenary meshes across frames while keeping rail lighting and speed colors updated live.
- **Baked Matrix Transforms**: Bakes each car's `StoredMatrixTransformations` (`Matrix4f` + `Matrix3f`) once per frame so model parts, displays, JCM scripts, and passenger panels multiply directly instead of re-evaluating trigonometry lambdas.
- **Platform Doorway Scan Caching**: Caches doorway bounding-box platform scans across frames while keeping live door animation updates. When **FangSu** replaces MTR's `canOpenDoors`, EMTRA caches the full doorway box scan while keeping live `IPlatformDoor.isLocked()` checks, FangSu and MTR door animations, and Metropolis hooks intact.
- **PIDS and Sign Rendering**: Batches PIDS world text and caches JCM font/label lookups. Railway signs and station names render past vanilla block entity distances (configurable via `stationSignRenderDistance`, default `160`, `0` = unlimited loaded chunks) with separated background/lettering depths to prevent z-fighting.
- **Lift Model Reuse**: Reuses one uploaded lift model per lift size instead of rebuilding lift meshes every frame (works with FangSu lifts too; pass `-Demtra.liftModelCache=false` to disable).

## Visual and Timing Fixes (Always Active)

- **Exact Frame Timing**: Advances vehicles using carried nanosecond frame deltas instead of truncating each frame to whole milliseconds, removing periodic one-tick stutter at high frame rates while preserving JCM's script clock (`Timing.delta`, `RateLimit`).
- **Half-Turn Rotation Precision**: Splits rotations near 180 degrees into two halves to prevent JOML float cosine snapping on level track.
- **Door Reload Fix**: Preserves train door animation state after model reloads without requiring `F3+T`.
- **Multiplayer Passenger Interpolation**: Animates riders from car-local movement with live `tickDelta` interpolation and vanilla seated poses for both local and remote passengers.
- **Model Subdivision (`subdivideModels`, default `true`)**: Splits long MTR model faces along a 1-block grid at load time so shader packs' distorted shadow maps do not cause long vehicle roofs to self-shadow. Applies after `F3+T`.

## Advanced SWAY and Articulated Models

Enable **Advanced SWAY** (`advancedSway`, default `false`) to replace MTR's built-in vehicle oscillation:

- `advancedSwayHorizontal`, `advancedSwayVertical`, `advancedSwayBrakePitch` (0% to 200%, default `100`): Independently tune lateral sway, vertical bounce, and braking pitch (capped at 0.05 degrees at 100%) plus post-stop settling.
- **Automatic Jacobs Articulation**: Model parts inside native bogie slots whose names begin a word with `artic` (such as `articularinside`, `Articulation_Outer`) are split from wheel parts automatically so wheels follow the rail while the articulation bridges the two swaying car ends.
- **Bogie Attachments**: List joint trim as a separate model in the native MTR bogie slot with `"emtraBogieAttachment": true` in its model properties JSON. Optional `emtraBogieAttachmentHalfLength` (default `0.5`) and `emtraBogieAttachmentHeight` (default `1.0`) define vertical contact planes in blocks relative to the bogie anchor.

## Optional JCM Vehicle Suspension API

On MTR 4.0.5 with JCM 2.3+, vehicle scripts can drive custom suspension poses via `com.egehew.emtra.api.VehicleSuspension` (automatically registered in JCM's class allowlist):

```js
var suspension = Packages.com.egehew.emtra.api.VehicleSuspension;

function render(ctx, state, vehicle) {
    var cars = ctx.getMyCars();
    var bodies = new Array(cars.length * 3).fill(0);
    var displacement = vehicle.getSpeedKmh() > 0 ? Math.sin(Date.now() / 200) * 0.004 : 0;
    for (var i = 0; i < cars.length; i++) {
        bodies[i * 3 + 1] = displacement;
    }
    suspension.submit(ctx, bodies, null, true);
}
```

- `submit(ctx, bodies, bogieAttachments, replaceStockOscillation)` accepts world-space XYZ block offsets in `ctx.getMyCars()` order (one triple per car body; two triples per car for bogie attachments; `null` supplies zero offsets).
- Body offsets move doors, floors, riding cameras, and JCM render anchors (`train.lastCarPosition`, `train.lastCarRotation`) so script-driven pantographs stay aligned with the catenary.
- Call `submit` every render callback; samples expire after 250 ms. Invalid contexts, array lengths, or non-finite values return `false` and keep the previous sample.

## Performance and Sway Debugging

Under the **Debugging** tab (all off by default):

- `renderStats`: Prints instancing, rail, catenary, lift, and sound filter statistics to the game log every 10 seconds.
- `swayDebug`: Writes ridden car pose, rider offset, and camera values to `logs/emtra-sway.log`.
