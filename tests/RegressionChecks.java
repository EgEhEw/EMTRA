import com.egehew.emtra.compat.AlternatePlatformConfig;
import com.egehew.emtra.compat.AlternatePlatformConfig.Provider;
import com.egehew.emtra.compat.EmtraMixinPlugin;
import com.egehew.emtra.compat.MagicMtrCompat;
import com.egehew.emtra.data.ArrivalRouting;
import com.egehew.emtra.data.DivertedVehicleState;
import com.egehew.emtra.data.RoutingPathData;
import com.egehew.emtra.data.SidingMufflerConfig;
import com.egehew.emtra.duck.IVehicle;
import com.egehew.emtra.render.FastOcclusionMath;
import com.egehew.emtra.render.DoorScan;
import com.egehew.emtra.render.MetropolisDoorPatch;
import com.egehew.emtra.render.PassengerStops;
import com.egehew.emtra.render.PassengerStopsPatch;
import com.egehew.emtra.render.EmtraClientConfig;
import com.egehew.emtra.render.DoorLoopPatch;
import com.egehew.emtra.signal.SignalHead;
import com.egehew.emtra.signal.SignalAspectConfig.LampColor;
import com.egehew.emtra.render.JcmCulledSoundPatch;
import com.egehew.emtra.render.JcmPidsCache;
import com.egehew.emtra.render.JcmClockFormat;
import com.egehew.emtra.render.RailQuadBuffer;
import com.egehew.emtra.render.RolledQuadCache;
import com.egehew.emtra.render.PidsTextPatch;
import com.egehew.emtra.render.RemotePlayerRidePatch;
import com.egehew.emtra.render.SparseOcclusionCache;
import com.egehew.emtra.render.VehicleRiderMath;
import com.egehew.emtra.render.VehicleSeatMath;
import com.egehew.emtra.render.VehicleSeatPosePatch;
import com.egehew.emtra.render.VehicleStopSmoothing;
import com.egehew.emtra.signal.EmtraPauseState;
import com.egehew.emtra.signal.EmtraSignalNetwork;
import com.egehew.emtra.signal.EmtraSignals;
import com.egehew.emtra.signal.SignalAspectConfig;
import com.egehew.emtra.signal.SignalBoundary;
import com.egehew.emtra.signal.SignalConfig;
import com.egehew.emtra.signal.SignalGroup;
import com.egehew.emtra.signal.SignalModelIds;
import com.egehew.emtra.signal.SignalState;
import com.egehew.emtra.signal.SignalType;
import org.mtr.core.data.*;
import org.mtr.core.serializer.JsonReader;
import org.mtr.core.serializer.JsonWriter;
import org.mtr.core.tool.Angle;
import org.mtr.mapping.tool.ColorHelper;
import org.mtr.libraries.com.google.gson.JsonArray;
import org.mtr.libraries.com.google.gson.JsonObject;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.jar.JarFile;

public final class RegressionChecks {
    private static int checks;
    private static final Data DATA = new Data() {};
    private static final Platform PRIMARY = platform(10);
    private static final Platform ALTERNATE = platform(20);
    private static final Platform NEXT = platform(30);
    private static final Siding SIDING = new Siding(new Position(0, 0, 0), new Position(10, 0, 0), 10, TransportMode.TRAIN, DATA);

    public static void main(String[] args) throws Exception {
        PassengerChecks.main(new String[0]);
        check(!MagicMtrCompat.isPresent(), "Magic must remain optional");
        testArrivals();
        testRouting();
        testProviderConfig();
        testMixinTargets();
        testRailBuffers();
        testRolledQuads();
        testPidsTextBatch();
        testJcmCulledSoundPatch();
        testJcmPidsCache();
        Locale original = Locale.getDefault(Locale.Category.FORMAT);
        try {
            for (Locale locale : List.of(Locale.US, Locale.forLanguageTag("ar-EG"), Locale.US)) {
                Locale.setDefault(Locale.Category.FORMAT, locale);
                for (long n : new long[]{0, 3, 12, 59, -1, 60}) {
                    check(JcmClockFormat.format("%02d", new Object[]{n}).equals(String.format("%02d", n)),
                            "Clock formatting matches JCM for " + n + " in " + locale);
                }
            }
            check(JcmClockFormat.format("%03d", new Object[]{2L}).equals("002"), "Unknown clock patterns pass through");
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, original);
        }
        testCreateSignalling();
        testSignalAspectConfig();
        testAutomaticHeads();
        testDoorScan();
        testDoorLoopPatch();
        testPassengerStops();
        testSingleplayerPauseClock();
        testSidingMufflerConfig();
        testDivertedVehiclePersistence();
        testFastOcclusion();
        testSeatFloorSafeguard();
        testRemoteVehicleRiderFixes();
        testVehicleStopSmoothing();
        testDoorClosingReservationLock();
        testSaveReloadClockAndLargeTickSignals();
        if (args.length > 0 && !args[0].isEmpty()) testMagicBytecode(Path.of(args[0]));
        if (args.length > 1) testFangsuDoors(Path.of(args[1]));
        System.out.println("PASS: " + checks + " regression checks");
    }

    private static Platform platform(long id) {
        JsonObject json = new JsonObject();
        json.addProperty("id", id);
        Platform platform = new Platform(new JsonReader(json), DATA);
        DATA.platformIdMap.put(platform.getId(), platform);
        return platform;
    }

    private static PathData path(long platform, long dwell, int stop, double start) {
        return new PathData(null, platform, dwell, stop, start, start + 10,
                new Position(10, 0, 0), Angle.W, new Position(0, 0, 0), Angle.E);
    }

    private static void addStop(Route route, Platform platform) {
        RoutePlatformData stop = new RoutePlatformData(platform.getId());
        stop.platform = platform;
        route.getRoutePlatforms().add(stop);
    }

    private static void testArrivals() {
        Depot depot = new Depot(TransportMode.TRAIN, DATA);
        Route route = new Route(TransportMode.TRAIN, DATA);
        addStop(route, PRIMARY); addStop(route, NEXT); addStop(route, PRIMARY);
        depot.routes.add(route);
        Trip trip = new Trip(route, 0, 0, SIDING);
        Trip.StopTime first = trip.addStopTime(100, 110, PRIMARY.getId(), 0, "");
        Trip.StopTime repeated = trip.addStopTime(300, 310, PRIMARY.getId(), 2, "");
        List<Vehicle> vehicles = List.of(new TestVehicle(1, path(PRIMARY.getId(), 1000, 0, 100)),
                new TestVehicle(2, path(ALTERNATE.getId(), 1000, 0, 100)));
        check(ArrivalRouting.getTargetPlatform(DATA, depot, vehicles, first, false, 2) == PRIMARY.getId(),
                "Scheduled arrival stays at its primary despite reverse alternative paths");
        check(ArrivalRouting.getTargetPlatform(DATA, depot, vehicles, first, true, 2) == ALTERNATE.getId(),
                "Diverted realtime arrival belongs at the alternate");
        check(ArrivalRouting.getTargetPlatform(DATA, depot, vehicles, first, true, 1) == PRIMARY.getId(),
                "Nondiverted realtime arrival stays at the primary");
        check(ArrivalRouting.getTargetPlatform(DATA, depot, vehicles, repeated, true, 2) == PRIMARY.getId(),
                "A diversion at the first visit must not move a later visit to that station");
        check(ArrivalRouting.getTargetPlatform(DATA, depot, List.of(), first, false, 1) != ALTERNATE.getId(),
                "Unstarted timetable train must not appear at an alternate");

        // Exercise MTR's actual candidate consumer and count logic, with the production
        // filter applied before invoking it (the same position as our cancellable HEAD).
        try {
            Siding siding = new Siding(new Position(0, 0, 0), new Position(10, 0, 0), 10, TransportMode.TRAIN, DATA);
            var lambda = Arrays.stream(Siding.class.getDeclaredMethods()).filter(m -> m.getName().equals("lambda$getArrivals$13")).findFirst().orElseThrow();
            lambda.setAccessible(true);
            ObjectArrayList<org.mtr.core.operation.ArrivalResponse> shared = new ObjectArrayList<>();
            for (int call = 0; call < 2; call++) {
                ObjectArrayList<org.mtr.core.operation.ArrivalResponse> candidates = new ObjectArrayList<>();
                long[] counter = new long[2];
                for (int departureIndex : new int[]{1, 2}) {
                    if (ArrivalRouting.getTargetPlatform(DATA, depot, vehicles, first, true, departureIndex) == ALTERNATE.getId()) {
                        lambda.invoke(siding, counter, 1L, ALTERNATE, candidates, trip, 0, first,
                                (long) departureIndex * 100, (long) departureIndex * 100 + 10, true, 0L, departureIndex, 0L);
                    }
                }
                check(candidates.size() == 1 && candidates.get(0).getDepartureIndex() == 2,
                        "count=1 evaluates the later diverted candidate after rejecting the first");
                shared.addAll(candidates);
            }
            check(shared.size() == 2, "Shared accumulator retains both sidings even with overlapping departure indices and count=1");
        } catch (ReflectiveOperationException exception) { throw new AssertionError(exception); }

        Route second = new Route(TransportMode.TRAIN, DATA);
        addStop(second, PRIMARY); addStop(second, ALTERNATE);
        depot.routes.add(second);
        Trip trip2 = new Trip(second, 1, 1, SIDING);
        check(ArrivalRouting.getStopIndex(depot, trip2.addStopTime(400, 410, ALTERNATE.getId(), 1, "")) == 3,
                "Shared terminus is counted once across consecutive routes");
    }

    private static void testRouting() {
        List<PathData> detour = List.of(path(0, 0, 0, 0), path(0, 1, 0, 10),
                path(0, 0, 0, 20), path(ALTERNATE.getId(), 1000, 1, 30), path(0, 0, 1, 40));
        int platformIndex = RoutingPathData.findPlatformIndex(detour, 0, ALTERNATE.getId());
        check(platformIndex == 3 && RoutingPathData.findPlatformEnd(detour, platformIndex) == 3,
                "Occupancy scan extends beyond a turnback to the actual alternate platform");
        check(RoutingPathData.findPlatformIndex(detour, 0, 999) == -1, "Incomplete detours without the target are rejected");
        List<PathData> terminal = List.of(path(PRIMARY.getId(), 1000, 1, 0), path(0, 0, 1, 10), path(99, 1, 2, 20));
        check(!RoutingPathData.hasPlatformAfter(terminal, 0, DATA), "Return siding is not a subsequent passenger stop");
        check(RoutingPathData.hasPlatformAfter(List.of(terminal.get(0), path(NEXT.getId(), 0, 2, 10)), 0, DATA),
                "A skipped passenger platform still counts as a subsequent route stop");
        for (long dwell : new long[]{0, 1, 12500}) {
            PathData copied = RoutingPathData.copyForService(detour.get(3), 50, 60,
                    List.of(path(PRIMARY.getId(), dwell, 1, 0)), DATA);
            check(copied.getDwellTime() == dwell && copied.getSavedRailBaseId() == ALTERNATE.getId()
                    && copied.getStopIndex() == 1 && copied.reversePositions && copied.getStartDistance() == 50,
                    "Diversion preserves skip/stop pattern and direction, dwell=" + dwell);
            check(detour.get(3).getDwellTime() == 1000, "Copy must not mutate cached detours");
        }
        PathData turnback = RoutingPathData.copyForService(detour.get(1), 10, 20,
                List.of(path(PRIMARY.getId(), 0, 0, 0)), DATA);
        check(turnback.getDwellTime() == 1, "Turnback dwell is preserved for skipped services");

        // Repeating-route splice regressions:
        // (a) Non-wrap diversion MUST preserve MTR's Double.MAX_VALUE sentinel so repeating loops never break!
        List<PathData> loopPath = List.of(
                path(0, 0, 0, 0),                    // 0: siding -> loop
                path(NEXT.getId(), 1000, 0, 10),     // 1 (repeatIndex1): stop 0
                path(0, 0, 0, 20),                   // 2: approach stop 1
                path(PRIMARY.getId(), 1000, 1, 30),  // 3: stop 1 primary
                path(0, 0, 1, 40),                   // 4: exit back to loop
                RoutingPathData.createRepeatingSentinel(50.0) // 5 (repeatIndex2): Double.MAX_VALUE sentinel
        );
        List<PathData> altMid = List.of(
                path(0, 0, 0, 0),                    // 0: divergence
                path(ALTERNATE.getId(), 1000, 1, 10),// 1: stop 1 alternate
                path(0, 0, 1, 20)                    // 2: merge rail
        );
        RoutingPathData.SpliceResult nonWrap = RoutingPathData.spliceAlternatePath(
                loopPath, altMid, 3, 1, 1, 4, 2, false, 1, 5, DATA
        );
        check(nonWrap.path.size() == 6 && nonWrap.repeatIndex1 == 1 && nonWrap.repeatIndex2 == 5
                && nonWrap.path.get(5).getEndDistance() == Double.MAX_VALUE && Math.abs(nonWrap.totalDistance - 50.0) < 0.01,
                "Non-wrap diversion preserves Double.MAX_VALUE repeating sentinel and exact loop bounds");

        // (b) Wrap-around diversion across 10 consecutive laps MUST NOT bloat path length or totalDistance,
        //     AND MUST close at a real dwell stop (dwellTime > 0) after >= vehicleLength of shared track
        //     so trains NEVER stop at a mid-track switch or teleport trailing cars sideways!
        List<PathData> topkapiLoop = List.of(
                path(0, 0, 0, 0),                    // 0: siding -> Topkapi P1
                path(PRIMARY.getId(), 20000, 0, 10), // 1: Topkapi P1 arrival (stop 0)
                path(0, 0, 0, 20),                   // 2 (repeatIndex1): reverse out of P1
                path(0, 0, 0, 30),                   // 3: P1 exit track (lower branch)
                path(0, 0, 0, 40),                   // 4: shared track #1 after switch (10m)
                path(0, 0, 0, 50),                   // 5: shared track #2 (10m)
                path(NEXT.getId(), 10000, 1, 60),    // 6: Next Station platform (10m, dwell=10000 -> total shared 30m >= 25m train!)
                path(0, 0, 1, 70),                   // 7: return track
                path(0, 0, 1, 80),                   // 8: Topkapi approach before switch
                path(0, 0, 1, 90),                   // 9: switch -> P1
                path(PRIMARY.getId(), 20000, 2, 100),// 10: Topkapi P1 (stop 2, loop end)
                RoutingPathData.createRepeatingSentinel(110.0) // 11 (repeatIndex2)
        );
        List<PathData> altToP2 = List.of(
                path(0, 0, 1, 0),                    // 0: shared approach
                path(0, 0, 1, 10),                   // 1 (divAltIndex): switch -> P2
                path(ALTERNATE.getId(), 20000, 2, 20), // 2: Topkapi P2
                path(0, 0, 2, 30),                   // 3: reverse out of P2
                path(0, 0, 2, 40),                   // 4: P2 crossover -> merge
                path(0, 0, 2, 50)                    // 5 (mergeAltIndex): matches topkapiLoop[4] (shared track #1!)
        );
        // Lap 1: wrap-around merge at switch (mergeCurrentIndex=4, dwell=0) MUST advance wrap close to [6] (NEXT, dwell=10000)
        RoutingPathData.SpliceResult wrappedLap1 = RoutingPathData.spliceAlternatePath(
                topkapiLoop, altToP2, 9, 1, 2, 4, 5, true, 2, 11, 25.0, DATA
        );
        int lap1R1 = (int) wrappedLap1.repeatIndex1;
        int lap1R2 = (int) wrappedLap1.repeatIndex2;
        check(lap1R1 == 7 && lap1R2 == wrappedLap1.path.size() - 1,
                "Wrap-around closes cleanly AFTER Next Station platform (r1=" + lap1R1 + ", r2=" + lap1R2 + ")");
        check(wrappedLap1.path.get(lap1R2 - 1).getDwellTime() == 10000
                && wrappedLap1.path.get(lap1R2 - 1).getSavedRailBaseId() == NEXT.getId(),
                "Wrap-around endpoint is a scheduled dwell platform (never stops at mid-track switch)");
        check(wrappedLap1.path.get(lap1R2).getEndDistance() == Double.MAX_VALUE,
                "Wrap-around preserves Double.MAX_VALUE repeating sentinel");
        // Verify 30m of identical shared track immediately precedes both r1 and r2 (>= 25m vehicle length -> zero sideways teleport!)
        double sharedSuffixLen = 0.0;
        for (int k = 1; k <= 3; k++) {
            PathData beforeR1 = wrappedLap1.path.get(lap1R1 - k);
            PathData beforeR2 = wrappedLap1.path.get(lap1R2 - k);
            check(beforeR1.getSavedRailBaseId() == beforeR2.getSavedRailBaseId()
                    && Math.abs(beforeR1.getRailLength() - beforeR2.getRailLength()) < 0.01,
                    "Shared suffix rail -" + k + " before r2 matches rail -" + k + " before r1");
            sharedSuffixLen += beforeR2.getRailLength();
        }
        check(sharedSuffixLen >= 25.0, "Identical shared suffix covers full train length (" + sharedSuffixLen + "m >= 25m)");

        // Lap 2..10: subsequent diversions back to P1 / P2 merge BEFORE r2 (non-wrap!) so path size stays constant forever!
        List<PathData> currentLoop = wrappedLap1.path;
        long r1 = wrappedLap1.repeatIndex1, r2 = wrappedLap1.repeatIndex2;
        int expectedSize = currentLoop.size();
        for (int lap = 2; lap <= 10; lap++) {
            long targetPlat = (lap % 2 == 0) ? PRIMARY.getId() : ALTERNATE.getId();
            List<PathData> altNext = List.of(
                    path(0, 0, 1, 0),
                    path(0, 0, 1, 10),
                    path(targetPlat, 20000, 2, 20),
                    path(0, 0, 2, 30),
                    path(0, 0, 2, 40),
                    path(0, 0, 2, 50) // matches currentLoop[13] (shared track #1 after P2/P1 exit)
            );
            RoutingPathData.SpliceResult nextLap = RoutingPathData.spliceAlternatePath(
                    currentLoop, altNext, 9, 1, 2, 13, 5, false, r1, r2, 25.0, DATA
            );
            currentLoop = nextLap.path;
            r1 = nextLap.repeatIndex1;
            r2 = nextLap.repeatIndex2;
            check(currentLoop.size() == expectedSize && r1 == lap1R1 && r2 == lap1R2
                    && currentLoop.get((int) r2).getEndDistance() == Double.MAX_VALUE
                    && currentLoop.get((int) r2 - 1).getDwellTime() == 10000,
                    "Alternating diversions across lap " + lap + " stay bounded at size=" + expectedSize);
        }

        // (c) Auto-heal corrupted out-of-range railProgress from older bloated saves,
        //     WITHOUT ever interrupting vanilla MTR's valid railProgress == totalDistance loop-end stop/dwell!
        double healed = RoutingPathData.wrapCorruptedProgress(loopPath, 135.0, 1, 5, 50.0);
        check(healed >= 10.0 && healed < 50.0 && Math.abs(healed - 15.0) < 0.01,
                "Corrupted railProgress beyond totalDistance wraps cleanly back into [repeat1Start, totalDistance) (got " + healed + ")");
        check(RoutingPathData.wrapCorruptedProgress(loopPath, 50.0, 1, 5, 50.0) < 0.0,
                "Valid vanilla MTR loop-end stop at railProgress == totalDistance is NOT interrupted by auto-heal");
        check(RoutingPathData.wrapCorruptedProgress(loopPath, 25.0, 1, 5, 50.0) < 0.0,
                "Healthy in-range railProgress is left untouched by auto-heal");
    }

    private static boolean railFrame(RailQuadBuffer buffer, int count, double camera, float bank, float v, int tint, boolean mixed) {
        buffer.begin(camera, -camera, camera);
        for (int i = 0; i < count; i++) {
            float x = (float) (i - camera), y = (float) camera, z = (float) -camera;
            buffer.add(x, y, z, x, y + bank, z + 1, x + 1, y + bank, z + 1, x + 1, y, z,
                    0, v, 1, 1 - v, tint, mixed && i == 2 ? 0 : 240);
        }
        return buffer.finish();
    }

    private static void testRolledQuads() {
        record Frame(Object emtra$core, boolean emtra$forward) implements RolledQuadCache.Frame {}
        Object core = new Object();
        Frame first = new Frame(core, true);
        double[] vertices = new double[12];
        check(roll(first, 1) == null, "Cold rail rotation");
        RolledQuadCache.save(vertices);
        check(roll(new Frame(core, true), 1) == vertices, "Recreated frame can reuse the same immutable geometry");
        check(roll(first, Math.nextUp(1.0)) == null, "Even a small change to the last corner recomputes the rotation");
        RolledQuadCache.save(null);
        check(roll(first, 1) == null, "Invalid rotation cannot publish a stale result");
        RolledQuadCache.save(vertices);
        check(roll(new Frame(core, false), 1) == null, "Reversing the track changes the roll angle");
        RolledQuadCache.save(vertices);
        check(roll(new Frame(new Object(), false), 1) == null, "A new roll profile invalidates the result");
        RolledQuadCache.save(vertices);
        check(roll(new Object(), 1) == null, "Unknown FangSu frame bypasses rotation cache");
        RolledQuadCache.clear();
        check(roll(new Frame(core, false), 1) == null, "Resource reload clears rail rotations");
        RolledQuadCache.clear();
    }

    private static double[] roll(Object frame, double z4) {
        return RolledQuadCache.lookup(frame, 0, 0, 0, 1, 0, 0, 1, 0, 1, 0, 0, z4);
    }

    private static void testRailBuffers() throws Exception {
        RailQuadBuffer b = new RailQuadBuffer();
        check(!railFrame(b, 32, 0, .2F, .25F, -1, false), "Capture draws the first rail frame normally");
        check(railFrame(b, 32, 135.123, .2F, .25F, -1, false), "Camera motion preserves post-roll geometry");
        check(railFrame(b, 32, -51.41, .2F, .25F, 0xff223344, false), "Flashing colour reuses geometry");
        // The speed preview changes tint without rebuilding the mesh. Compare against
        // GraphicsHolder's own ARGB decoder, including MTR 4.0.5's emerald (60 km/h).
        for (int argb : new int[]{0xff00d93a, 0xff707070, 0xff7f3fb2, 0xff5cdbd5, 0xff00ff00,
                0xffff0000, 0xff0000ff, 0xff000000, 0xffffffff, 0x80123456, 0xff00d93a}) {
            int[] expected = new int[1];
            ColorHelper.unpackColor(argb, (alpha, red, green, blue) ->
                    expected[0] = (red << 24) | (green << 16) | (blue << 8) | alpha);
            check(railFrame(b, 32, 0, .2F, .25F, argb, false) && b.modelRgba() == expected[0],
                    "Cached GPU colour must match the direct rail preview for ARGB " + Integer.toHexString(argb));
        }
        check(!railFrame(b, 32, 0, .22F, .25F, -1, false), "Changing rail bank rejects stale mesh");
        check(!railFrame(b, 32, 0, .22F, .75F, -1, false), "Reversed one-way UV rejects stale mesh");
        check(!railFrame(b, 16, 0, .22F, .75F, -1, false), "Shorter visible span drops old tail");
        check(!railFrame(b, 16, 0, .22F, .75F, -1, true), "Mixed segment lighting uses MTR drawing");
        check(!railFrame(b, 16, 0, .22F, .75F, -1, false)
                && railFrame(b, 16, 0, .22F, .75F, -1, false), "Stable geometry recovers after fallback");
        check(!railFrame(b, 2049, 0, .22F, .75F, -1, false), "Oversized batches stay on original path");
        check(!railFrame(b, 0, 0, 0, 0, 0, false), "Empty rail frame cannot reuse old mesh");

        ClassNode rails = readClass(org.mtr.mod.render.RenderRails.class);
        MethodNode render = rails.methods.stream().filter(m -> m.name.equals("render") && m.desc.equals("()V")).findFirst().orElseThrow();
        int starts = 0, ends = 0, shadows = 0, flash = 0;
        for (AbstractInsnNode insn : render.instructions) {
            if (insn instanceof IntInsnNode val && val.getOpcode() == Opcodes.BIPUSH) {
                if (val.operand == -16) starts++;
                if (val.operand == 16) ends++;
            }
            if (insn instanceof MethodInsnNode call && call.name.equals("renderingShadows")) shadows++;
            if (insn instanceof MethodInsnNode call && call.name.equals("getFlashingLight")) flash++;
        }
        check(starts == 3 && ends == 3 && flash == 1, "MTR node search is the expected 33-cubed loop");
        check(shadows == 1, "Rail pass has one shadow check to reuse");
        check(rails.methods.stream().anyMatch(m -> m.name.equals("lambda$render$8")
                && m.desc.equals("(Lorg/mtr/mapping/holder/BlockState;Lorg/mtr/mapping/holder/BlockPos;)Z")), "MTR node predicate matches");
        check(rails.methods.stream().anyMatch(m -> m.name.equals("renderNode")
                && m.desc.equals("(Lorg/mtr/mapping/holder/BlockState;Lorg/mtr/mapping/holder/BlockPos;Ljava/util/function/BooleanSupplier;I)V")), "MTR node renderer matches");
    }

    private static void testMixinTargets() throws Exception {
        ClassNode core = readClass(Siding.class);
        ClassNode mixin = readClass(com.egehew.emtra.mixin.SidingMixin.class);
        MethodNode handler = mixin.methods.stream().filter(m -> m.name.equals("emtra$filterArrival")).findFirst().orElseThrow();
        String targetDescriptor = handler.desc.replace("Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;", "");
        check(core.methods.stream().anyMatch(m -> m.name.equals("lambda$getArrivals$13") && m.desc.equals(targetDescriptor)),
                "Cancellable arrival filter descriptor matches MTR 4.0.5's candidate consumer");
        ClassNode vehicle = readClass(com.egehew.emtra.mixin.VehicleMixin.class);
        check(vehicle.methods.stream().noneMatch(m -> m.name.contains("RailBlockedDistance")),
                "Vehicle mixin cannot override MTR signal reservations");
        EmtraMixinPlugin plugin = new EmtraMixinPlugin();
        check(plugin.shouldApplyMixin("", "com.egehew.emtra.mixin.DashboardScreenMixin"), "EMTRA menu remains without Magic");
        check(!plugin.shouldApplyMixin("", "com.egehew.emtra.mixin.ArrivalsRequestCompatMixin"), "No Magic request patch without Magic");
    }

    private static void testProviderConfig() throws Exception {
        Path config = Path.of("config", "emtra-common.properties");
        check(AlternatePlatformConfig.getConfiguredProvider() == Provider.EMTRA, "Default provider remains EMTRA");
        check(Files.readString(config).contains("alternatePlatformSystem=EMTRA"), "Write the default config on first launch");
        AlternatePlatformConfig.setConfiguredProvider(Provider.MAGIC);
        check(AlternatePlatformConfig.getConfiguredProvider() == Provider.MAGIC, "Select only one provider in the config");
        check(Files.readString(config).contains("alternatePlatformSystem=MAGIC"), "Persist the new provider for the next launch");
        check(SignalConfig.isCreateSignalsEnabled(), "Create-style signals enabled by default");
        SignalConfig.setCreateSignalsEnabled(false);
        check(!SignalConfig.isCreateSignalsEnabled(), "Toggle Create-style signals off live");
        String afterToggle = Files.readString(config);
        check(afterToggle.contains("createStyleSignals=false") && afterToggle.contains("alternatePlatformSystem=MAGIC"),
                "Toggling signals preserves alternatePlatformSystem");
        SignalConfig.setCreateSignalsEnabled(true);
        check(SignalConfig.isCreateSignalsEnabled(), "Toggle Create-style signals back on live");
    }

    private static Rail straightRail(Position a, Position b) {
        var angles = Rail.getAngles(a, 0, b, 0);
        return Rail.newRail(a, angles.left(), b, angles.right(), Rail.Shape.QUADRATIC, 0,
                new ObjectArrayList<>(), 80, 80, false, false, true, false, true, TransportMode.TRAIN);
    }

    private static Rail straightRailZ(Position a, Position b) {
        var angles = Rail.getAngles(a, 90, b, 90);
        return Rail.newRail(a, angles.left(), b, angles.right(), Rail.Shape.QUADRATIC, 0,
                new ObjectArrayList<>(), 80, 80, false, false, true, false, true, TransportMode.TRAIN);
    }

    private static Vehicle signalVehicle(Data railData, long id, double length, List<Rail> rails, List<Position> nodes) {
        return signalVehicle(railData, id, length, rails, nodes, 0L);
    }

    private static Vehicle signalVehicle(Data railData, long id, double length, List<Rail> rails, List<Position> nodes, long firstDwell) {
        ObjectArrayList<PathData> path = new ObjectArrayList<>();
        double dist = 0;
        for (int i = 0; i < rails.size(); i++) {
            Rail r = rails.get(i);
            Position start = nodes.get(i);
            Position end = nodes.get(i + 1);
            double rLen = r.railMath.getLength();
            path.add(new PathData(r, 0, i == 0 ? firstDwell : 0, 0, dist, dist + rLen, start, r.getStartAngle(start), end, r.getStartAngle(end)));
            dist += rLen;
        }
        JsonObject root = new JsonObject();
        JsonArray pathArr = new JsonArray();
        for (PathData pd : path) {
            JsonObject pdObj = new JsonObject();
            pd.serializeData(new JsonWriter(pdObj));
            pathArr.add(pdObj);
        }
        root.add("path", pathArr);
        JsonArray cars = new JsonArray();
        JsonObject car = new JsonObject();
        car.addProperty("length", length);
        cars.add(car);
        root.add("vehicleCars", cars);
        root.addProperty("totalVehicleLength", length);
        root.addProperty("totalDistance", dist);
        root.addProperty("deceleration", 0.00001);
        root.addProperty("acceleration", 0.00001);
        VehicleExtraData extra = new VehicleExtraData(new JsonReader(root));
        PathData.writePathCache(extra.immutablePath, railData, TransportMode.TRAIN);
        return new SignalTestVehicle(id, extra);
    }

    private static void testCreateSignalling() throws Exception {
        // 1. Mid-rail splitting: single 30-block rail with TWO signals in the middle (at 10m and 20m) -> 3 distinct blocks!
        Data d1 = new Data() {};
        Position p0 = new Position(0, 64, 0), p30 = new Position(30, 64, 0);
        Rail longRail = straightRail(p0, p30);
        d1.rails.add(longRail);
        d1.sync();

        Path saveFile = Path.of("emtra_signals_test.json");
        EmtraSignalNetwork net1 = new EmtraSignalNetwork(saveFile);
        SignalBoundary b1 = net1.upsertSignalBox(1001L, p0, p30, 10.0, true, SignalType.ENTRY_SIGNAL, false);
        SignalBoundary b2 = net1.upsertSignalBox(1002L, p0, p30, 20.0, true, SignalType.ENTRY_SIGNAL, false);
        // Place opposite-direction box within MERGE_DISTANCE of b1 -> merges into dual signal!
        SignalBoundary b1Dual = net1.upsertSignalBox(1003L, p0, p30, 10.3, false, SignalType.ENTRY_SIGNAL, false);
        check(b1 == b1Dual && b1.isDual(), "Opposite signal within 0.6m merges into dual boundary");

        net1.rebuildGroups(d1);
        check(net1.getGroupCount() == 3, "Single rail with 2 mid-rail signals splits into 3 distinct blocks");
        UUID gLeft = net1.getGroupAt(longRail.getHexId(), 5.0);
        UUID gMid = net1.getGroupAt(longRail.getHexId(), 15.0);
        UUID gRight = net1.getGroupAt(longRail.getHexId(), 25.0);
        check(gLeft != null && gMid != null && gRight != null
                && !gLeft.equals(gMid) && !gMid.equals(gRight) && !gLeft.equals(gRight),
                "Mid-rail sub-segments map to 3 separate groups");
        check(net1.getGroup(gLeft).color != net1.getGroup(gMid).color
                && net1.getGroup(gMid).color != net1.getGroup(gRight).color,
                "Adjacent signal blocks receive distinct visualizer colors");

        // Persistence round-trip (including default NONE + arbitrary community pack model IDs per side!)
        check(SignalModelIds.isNone(b1.getModelId(true)) && SignalModelIds.isNone(b1.getModelId(false)),
                "Default track signal model is empty (None)");
        net1.updateSignalBoxSettings(1001L, SignalType.ENTRY_SIGNAL, "community_pack:eurobalise");
        net1.updateSignalBoxSettings(1003L, SignalType.CROSS_SIGNAL, "tcdd:pzb_magnet");
        net1.saveIfDirty(true);
        EmtraSignalNetwork reloaded = new EmtraSignalNetwork(saveFile);
        reloaded.load();
        SignalBoundary reloadedB1 = reloaded.getBoundaryForBox(1003L);
        check(reloaded.getBoundaryCount() == 2 && reloadedB1.isDual()
                && "community_pack:eurobalise".equals(reloadedB1.getModelId(true))
                && "tcdd:pzb_magnet".equals(reloadedB1.getModelId(false))
                && SignalModelIds.isNone(reloaded.getBoundaryForBox(1002L).getModelId(true)),
                "Signal boundaries and custom community model IDs persist and reload cleanly from JSON");

        // 2. Create Chain (CROSS_SIGNAL) junction test:
        //    Approach (0->20) --[CROSS C @ 18m]--> Junction (20->40, splits to A and B):
        //      Branch A: (20,64,0) -> (40,64,0) -> [ENTRY A @ 2m on A2] -> (60,64,0)
        //      Branch B: (20,64,0) -> (40,64,10) -> [ENTRY B @ 2m on B2] -> (60,64,10)
        Data d2 = new Data() {};
        Position n0 = new Position(0, 64, 0), n20 = new Position(20, 64, 0);
        Position n40a = new Position(40, 64, 0), n60a = new Position(60, 64, 0);
        Position n40b = new Position(40, 64, 10), n60b = new Position(60, 64, 10);
        Rail rApp = straightRail(n0, n20);
        Rail rJA = straightRail(n20, n40a);
        Rail rA = straightRail(n40a, n60a);
        var bAngles = Rail.getAngles(n20, 0, n40b, 0);
        Rail rJB = Rail.newRail(n20, bAngles.left(), n40b, bAngles.right(), Rail.Shape.QUADRATIC, 0,
                new ObjectArrayList<>(), 80, 80, false, false, true, false, true, TransportMode.TRAIN);
        Rail rB = straightRail(n40b, n60b);
        d2.rails.add(rApp); d2.rails.add(rJA); d2.rails.add(rA); d2.rails.add(rJB); d2.rails.add(rB);
        d2.sync();

        EmtraSignalNetwork net2 = new EmtraSignalNetwork(null);
        SignalBoundary sigC = net2.upsertSignalBox(2001L, n0, n20, 18.0, true, SignalType.CROSS_SIGNAL, false);
        SignalBoundary sigA = net2.upsertSignalBox(2002L, n40a, n60a, 2.0, true, SignalType.ENTRY_SIGNAL, false);
        SignalBoundary sigB = net2.upsertSignalBox(2003L, n40b, n60b, 2.0, true, SignalType.ENTRY_SIGNAL, false);

        Vehicle trainOnA = signalVehicle(d2, 101L, 8.0, List.of(rApp, rJA, rA), List.of(n0, n20, n40a, n60a));
        Vehicle trainOnB = signalVehicle(d2, 102L, 8.0, List.of(rApp, rJB, rB), List.of(n0, n20, n40b, n60b));
        Vehicle approachingA = signalVehicle(d2, 201L, 8.0, List.of(rApp, rJA, rA), List.of(n0, n20, n40a, n60a));
        Vehicle approachingB = signalVehicle(d2, 202L, 8.0, List.of(rApp, rJB, rB), List.of(n0, n20, n40b, n60b));

        // Case 2a: All empty -> sigA GREEN, sigB GREEN, sigC (CROSS) GREEN!
        net2.beginTickExplicit(d2, List.of(), v -> 0.0);
        net2.endTick(d2);
        check(sigA.getState(true) == SignalState.GREEN && sigB.getState(true) == SignalState.GREEN
                && sigC.getState(true) == SignalState.GREEN,
                "Chain signal is GREEN when all exit blocks are free");

        // Case 2b: Branch A occupied, Branch B free -> sigA RED, sigB GREEN, sigC (CROSS) YELLOW!
        double progressInA = rApp.railMath.getLength() + rJA.railMath.getLength() + 12.0;
        net2.beginTickExplicit(d2, List.of(trainOnA), v -> progressInA);
        net2.endTick(d2);
        check(sigA.getState(true) == SignalState.RED && sigB.getState(true) == SignalState.GREEN
                && sigC.getState(true) == SignalState.YELLOW,
                "Chain signal turns YELLOW when one exit is RED and another is GREEN (exact Create logic)");

        // Train heading to occupied Branch A MUST stop BEFORE Chain Signal C (at 18.0 - 0.5 = 17.5 -> dist 7.5 from 10.0)!
        double stopA = net2.scout(approachingA, 10.0, 15.0, 100.0, true, false);
        check(stopA >= 0.0 && Math.abs(stopA - 7.5) < 0.05,
                "Train routed to blocked exit stops before Chain Signal instead of entering junction (got " + stopA + ")");

        // Train heading to FREE Branch B clears Chain Signal C and reserves BOTH junction and Branch B!
        double stopB = net2.scout(approachingB, 10.0, 15.0, 100.0, true, false);
        check(stopB < 0.0, "Train routed to clear exit passes YELLOW Chain Signal");
        net2.endTick(d2);
        check(sigC.getState(true) == SignalState.YELLOW && sigB.getState(true) == SignalState.GREEN,
                "Reserving chain keeps own signals clear while locking junction");

        // Case 2c: Both Branch A and Branch B occupied -> sigC (CROSS) RED!
        double progressInB = rApp.railMath.getLength() + rJB.railMath.getLength() + 12.0;
        net2.clearAllReservations();
        net2.beginTickExplicit(d2, List.of(trainOnA, trainOnB), v -> v == trainOnA ? progressInA : progressInB);
        net2.endTick(d2);
        check(sigA.getState(true) == SignalState.RED && sigB.getState(true) == SignalState.RED
                && sigC.getState(true) == SignalState.RED,
                "Chain signal turns RED when ALL exit blocks are blocked");

        // Case 2d: Redstone forcedRed on sigB -> sigB RED!
        net2.setSignalBoxPower(2003L, true);
        net2.beginTickExplicit(d2, List.of(), v -> 0.0);
        net2.endTick(d2);
        check(sigB.getState(true) == SignalState.RED && sigC.getState(true) == SignalState.YELLOW,
                "Redstone forcedRed turns ENTRY signal RED and upstream CHAIN signal YELLOW");

        // 3. Geometric diamond crossing (no shared node) shares occupancy & color!
        Data d3 = new Data() {};
        Position h1 = new Position(0, 64, 10), h2 = new Position(20, 64, 10);
        Position v1 = new Position(10, 64, 0), v2 = new Position(10, 64, 20);
        Rail rH = straightRail(h1, h2);
        Rail rV = straightRailZ(v1, v2);
        d3.rails.add(rH); d3.rails.add(rV);
        d3.sync();
        EmtraSignalNetwork net3 = new EmtraSignalNetwork(null);
        SignalBoundary sH = net3.upsertSignalBox(3001L, h1, h2, 2.0, true, SignalType.ENTRY_SIGNAL, false);
        SignalBoundary sV = net3.upsertSignalBox(3002L, v1, v2, 2.0, true, SignalType.ENTRY_SIGNAL, false);
        net3.rebuildGroups(d3);
        SignalGroup gH = net3.getGroup(sH.getGroup(true));
        SignalGroup gV = net3.getGroup(sV.getGroup(true));
        check(gH != null && gV != null && gH.intersectingResolved.contains(gV) && gH.color == gV.color,
                "Diamond rail crossing links intersecting signal groups and matches their color");
        Vehicle crossTrain = signalVehicle(d3, 301L, 6.0, List.of(rH), List.of(h1, h2));
        net3.beginTickExplicit(d3, List.of(crossTrain), v -> 14.0);
        net3.endTick(d3);
        check(sH.getState(true) == SignalState.RED && sV.getState(true) == SignalState.RED,
                "Train on horizontal diamond crossing turns vertical crossing signal RED too");

        // 4. Chain signal turns YELLOW even if a platform boundary only has a box facing OUT of the platform!
        EmtraSignalNetwork net4 = new EmtraSignalNetwork(null);
        SignalBoundary sigC4 = net4.upsertSignalBox(4001L, n0, n20, 18.0, true, SignalType.CROSS_SIGNAL, false);
        // Platform A boundary ONLY has a box pointing OUT (forward=false), Platform B has normal entry box.
        net4.upsertSignalBox(4002L, n40a, n60a, 2.0, false, SignalType.ENTRY_SIGNAL, false);
        net4.upsertSignalBox(4003L, n40b, n60b, 2.0, true, SignalType.ENTRY_SIGNAL, false);
        net4.beginTickExplicit(d2, List.of(trainOnA), v -> progressInA);
        net4.endTick(d2);
        check(sigC4.getState(true) == SignalState.YELLOW,
                "Chain signal turns YELLOW when one platform is occupied even with exit-only platform box");

        // 5. Reservation distance cap: train 35m before GREEN entry signal does NOT reserve/flip opposing signal early,
        //    yet STILL stops smoothly for a RED signal 35m ahead!
        Data d5 = new Data() {};
        Position q0 = new Position(0, 64, 0), q60 = new Position(60, 64, 0);
        Rail rLong = straightRail(q0, q60);
        d5.rails.add(rLong);
        d5.sync();
        EmtraSignalNetwork net5 = new EmtraSignalNetwork(null);
        SignalBoundary midSig = net5.upsertSignalBox(5001L, q0, q60, 45.0, true, SignalType.ENTRY_SIGNAL, false);
        SignalBoundary oppSig = net5.upsertSignalBox(5002L, q0, q60, 45.2, false, SignalType.ENTRY_SIGNAL, false);
        Vehicle fastTrain = signalVehicle(d5, 501L, 8.0, List.of(rLong), List.of(q0, q60));
        net5.beginTickExplicit(d5, List.of(fastTrain), v -> 10.0);
        double farGreen = net5.scout(fastTrain, 10.0, 50.0, 60.0, true, false);
        net5.endTick(d5);
        SignalGroup aheadGroup = net5.getGroup(midSig.getGroup(true));
        check(farGreen < 0.0 && net5.getActiveReservationCount() == 0
                && aheadGroup != null && !aheadGroup.isAnyReserved()
                && midSig.getState(true) == SignalState.GREEN && oppSig.getState(false) == SignalState.RED,
                "Fast train 35m before GREEN signal does not prematurely reserve the ahead block");
        // Forced red 35m ahead MUST still be seen within braking distance so train brakes smoothly!
        net5.setSignalBoxPower(5001L, true);
        double farRed = net5.scout(fastTrain, 10.0, 50.0, 60.0, true, false);
        check(farRed >= 0.0 && Math.abs(farRed - 34.5) < 0.05,
                "Fast train still brakes cleanly for RED signal 35m ahead (got " + farRed + ")");
        // When close (4m away) from GREEN signal, it DOES reserve smoothly right before crossing!
        net5.setSignalBoxPower(5001L, false);
        double nearGreen = net5.scout(fastTrain, 41.0, 15.0, 60.0, true, false);
        check(nearGreen < 0.0 && net5.getActiveReservationCount() == 1,
                "Train right before GREEN signal (4m) reserves block cleanly before crossing");

        // 6. Vanilla MTR signal conflict protection system:
        //    When a save has vanilla MTR signal colors on any rail and no world decision yet,
        //    needsConflictPrompt() is true and EMTRA safely defers to vanilla MTR until the player decides.
        EmtraSignals.resetWorldState();
        Path worldRoot = Path.of("emtra_protection_world");
        org.mtr.core.simulation.Simulator testSim = new org.mtr.core.simulation.Simulator(
                "overworld", new String[]{"overworld"}, worldRoot, false
        );
        Rail mtrSignaledRail = straightRail(new Position(0, 64, 0), new Position(20, 64, 0));
        org.mtr.core.data.SignalModification mod = new org.mtr.core.data.SignalModification(
                new Position(0, 64, 0), new Position(20, 64, 0), false
        );
        mod.putColorToAdd(0xFF0000);
        mtrSignaledRail.applyModification(mod);
        testSim.rails.add(mtrSignaledRail);
        testSim.sync();
        EmtraSignals.onSimulatorCreated(testSim, worldRoot, worldRoot.resolve("overworld"));
        check(EmtraSignals.getTotalMtrSignaledRailCount() == 1 && EmtraSignals.needsConflictPrompt(),
                "Protection system detects vanilla MTR signaled rails and triggers conflict prompt");
        check(!EmtraSignals.isEffectiveCreateSignalsEnabled(true),
                "While conflict prompt is undecided, vanilla MTR signals remain safely active");
        EmtraSignals.setWorldSignalMode(EmtraSignals.WorldSignalMode.EMTRA);
        check(!EmtraSignals.needsConflictPrompt() && EmtraSignals.isEffectiveCreateSignalsEnabled(false),
                "Choosing EMTRA in conflict prompt enables EMTRA signals and clears prompt");
        // Simulate reloading the same world: saved choice persists!
        EmtraSignals.onSimulatorStopped(testSim);
        EmtraSignals.onSimulatorCreated(testSim, worldRoot, worldRoot.resolve("overworld"));
        check(EmtraSignals.getWorldSignalMode() == EmtraSignals.WorldSignalMode.EMTRA && !EmtraSignals.needsConflictPrompt(),
                "World signal decision persists cleanly across world reload");
        EmtraSignals.resetWorldState();

        // 7. Create-faithful pass-through on opposite-direction one-way boundaries & zero phantom reservations:
        //    Layout: n0->n20 --[CROSS C7 @18m]--> splits into:
        //      Branch A: rJA has staggered opposite-direction box oppA (@10m, facing BACKWARD only!) -> [ENTRY A7 @2m on rA]
        //      Branch B: rJB -> [ENTRY B7 @2m on rB]
        EmtraSignalNetwork net7 = new EmtraSignalNetwork(null);
        SignalBoundary sigC7 = net7.upsertSignalBox(7001L, n0, n20, 18.0, true, SignalType.CROSS_SIGNAL, false);
        SignalBoundary oppA = net7.upsertSignalBox(7002L, n20, n40a, 10.0, false, SignalType.CROSS_SIGNAL, false);
        SignalBoundary sigA7 = net7.upsertSignalBox(7003L, n40a, n60a, 2.0, true, SignalType.ENTRY_SIGNAL, false);
        SignalBoundary sigB7 = net7.upsertSignalBox(7004L, n40b, n60b, 2.0, true, SignalType.ENTRY_SIGNAL, false);

        // 7a. Branch A occupied past sigA7 (beyond opposite-direction oppA!), Branch B free -> sigC7 MUST be YELLOW!
        net7.beginTickExplicit(d2, List.of(trainOnA), v -> progressInA);
        net7.endTick(d2);
        check(sigA7.getState(true) == SignalState.RED && sigB7.getState(true) == SignalState.GREEN
                && sigC7.getState(true) == SignalState.YELLOW,
                "Chain signal walks through back-facing one-way boundary to see downstream RED exit (YELLOW)");

        // 7b. Approaching train heading to blocked Branch A passes back of oppA while scouting:
        //     MUST stop BEFORE sigC7 and MUST NOT leave any phantom reservation on the intermediate block!
        double stopC7 = net7.scout(approachingA, 15.0, 10.0, 100.0, true, false);
        check(stopC7 >= 0.0 && Math.abs(stopC7 - 2.5) < 0.05 && net7.getActiveReservationCount() == 0,
                "Blocked chain through back-facing boundary stops before CROSS signal with ZERO phantom reservations (stop="
                        + stopC7 + ", res=" + net7.getActiveReservationCount() + ")");

        // 7c. Intermediate block (between oppA @10m on rJA and sigA7 @2m on rA) occupied while sigA7 & sigB7 are GREEN -> sigC7 MUST be YELLOW!
        double progressMidA = rApp.railMath.getLength() + 19.0; // tail at 11.0m on rJA (strictly past oppA @10m!), head at 19.0m
        net7.beginTickExplicit(d2, List.of(trainOnA), v -> progressMidA);
        net7.endTick(d2);
        check(sigA7.getState(true) == SignalState.GREEN && sigB7.getState(true) == SignalState.GREEN
                && sigC7.getState(true) == SignalState.YELLOW,
                "Occupied intermediate block past back-facing boundary marks that branch blocked (YELLOW)");

        // 7d. Departing train with reserveRail=false (simulating terminus doorCooldown > 0):
        //     Sees clear path (-1.0) so doors can close, yet holds ZERO premature reservations!
        net7.beginTickExplicit(d2, List.of(), v -> 0.0);
        double doorCheck = net7.scout(approachingB, 16.0, 0.0, 100.0, false, true);
        check(doorCheck < 0.0 && net7.getActiveReservationCount() == 0,
                "Stopped train with doors still closing (reserveRail=false) checks green without reserving crossing");
        check(oppA.hasBoxes(false) && !oppA.hasBoxes(true),
                "Opposite-direction one-way boundary retains only its back-facing box");

        // Reversing on a long platform leaves a short train well behind its departure signal.
        Vehicle turnback = signalVehicle(d2, 711L, 8.0, List.of(rApp, rApp, rJA, rA),
                List.of(n20, n0, n20, n40a, n60a), 90000L);
        EmtraSignalNetwork turnNet = new EmtraSignalNetwork(null);
        turnNet.upsertSignalBox(7101L, n0, n20, 18.0, true, SignalType.CROSS_SIGNAL, false);
        turnNet.upsertSignalBox(7102L, n40a, n60a, 2.0, true, SignalType.ENTRY_SIGNAL, false);
        turnNet.beginTickExplicit(d2, List.of(trainOnA), v -> progressInA);
        check(turnNet.scout(turnback, 28, 0, 80, true, true) >= 0 && turnNet.getActiveReservationCount() == 0,
                "Short reversing train waits with doors open for an occupied exit");
        turnNet.beginTickExplicit(d2, List.of(), v -> 0);
        check(turnNet.scout(turnback, 28, 0, 80, true, true) < 0 && turnNet.getActiveReservationCount() >= 2,
                "Short reversing train claims the clear crossover at door close");
        check(turnNet.scout(approachingA, 16, 0, 60, true, true) >= 0,
                "Competing train cannot steal the crossing on the same tick");
        check(turnNet.scout(turnback, 28.01, 0, 80, true, false) < 0 && turnNet.getActiveReservationCount() >= 2,
                "Own reservation permits immediate departure and stays locked while rolling out");

        turnNet.clearVehicleReservations(turnback.getId());
        check(turnNet.scout(approachingA, 16, 0, 60, true, true) < 0,
                "Waiting competitor can depart as soon as the reservation is released");

        // 8. Signal-aware alternate platform check: isPathRangeBlocked detects occupied or reserved platform blocks!
        net7.beginTickExplicit(d2, List.of(trainOnA), v -> progressInA);
        check(net7.isPathRangeBlocked(trainOnA.vehicleExtraData.immutablePath, 2, 2, approachingA.getId()),
                "isPathRangeBlocked detects occupied platform block for another vehicle");
        check(!net7.isPathRangeBlocked(trainOnA.vehicleExtraData.immutablePath, 2, 2, trainOnA.getId()),
                "isPathRangeBlocked ignores self occupancy");
        check(!net7.isPathRangeBlocked(trainOnB.vehicleExtraData.immutablePath, 2, 2, approachingB.getId()),
                "isPathRangeBlocked reports free alternate platform block as clear");

        // 8b. Multi-boundary switch/throat rail checks ALL sub-segments (not just midpoint len * 0.5).
        EmtraSignalNetwork net8b = new EmtraSignalNetwork(null);
        net8b.upsertSignalBox(8001L, n20, n40a, 5.0, true, SignalType.CROSS_SIGNAL, false);
        net8b.upsertSignalBox(8002L, n20, n40a, 14.0, true, SignalType.ENTRY_SIGNAL, false);
        double progressFirstSubSeg = rApp.railMath.getLength() + 3.0; // inside [0..5], well before midpoint 10m
        net8b.beginTickExplicit(d2, List.of(trainOnA), v -> progressFirstSubSeg);
        check(net8b.isPathRangeBlocked(trainOnA.vehicleExtraData.immutablePath, 1, 2, approachingA.getId()),
                "isPathRangeBlocked catches occupancy in first sub-segment before midpoint of multi-boundary switch rail");
        double progressLastSubSeg = rApp.railMath.getLength() + 18.0; // inside [14..20], past midpoint 10m
        net8b.beginTickExplicit(d2, List.of(trainOnA), v -> progressLastSubSeg);
        check(net8b.isPathRangeBlocked(trainOnA.vehicleExtraData.immutablePath, 1, 2, approachingA.getId()),
                "isPathRangeBlocked catches occupancy in last sub-segment past midpoint of multi-boundary switch rail");
        check(!net8b.isPathRangeBlocked(trainOnA.vehicleExtraData.immutablePath, 1, 2, trainOnA.getId()),
                "isPathRangeBlocked ignores self occupancy across multi-boundary switch rail");

        // 9. ATO Transition Signal (3rd mode: ENTRY -> CROSS -> ATO -> ENTRY):
        //    Corridor: p0 --rA--> p1 [CROSS 501] --rB--> p2 [ATO 502] --rC--> p3 [opp-dir ENTRY 503 <-] --rD--> p4 [ENTRY 504 ->] --rE--> p5
        check(SignalType.ENTRY_SIGNAL.next() == SignalType.CROSS_SIGNAL
                && SignalType.CROSS_SIGNAL.next() == SignalType.ATO_SIGNAL
                && SignalType.ATO_SIGNAL.next() == SignalType.ENTRY_SIGNAL,
                "SignalType cycles ENTRY -> CROSS -> ATO -> ENTRY");
        check(SignalType.fromOrdinal(SignalType.ATO_SIGNAL.ordinal()) == SignalType.ATO_SIGNAL,
                "SignalType.fromOrdinal round-trips ATO_SIGNAL");

        Data dAto = new Data() {};
        Position ap0 = new Position(0, 64, 100);
        Position ap1 = new Position(30, 64, 100);
        Position ap2 = new Position(60, 64, 100);
        Position ap3 = new Position(90, 64, 100);
        Position ap4 = new Position(120, 64, 100);
        Position ap5 = new Position(150, 64, 100);
        Rail ar1 = Rail.newRail(ap0, Angle.E, ap1, Angle.W, Rail.Shape.QUADRATIC, 0,
                new ObjectArrayList<>(), 80, 80, false, false, false, false, false, TransportMode.TRAIN);
        Rail ar2 = Rail.newRail(ap1, Angle.E, ap2, Angle.W, Rail.Shape.QUADRATIC, 0,
                new ObjectArrayList<>(), 80, 80, false, false, false, false, false, TransportMode.TRAIN);
        Rail ar3 = Rail.newRail(ap2, Angle.E, ap3, Angle.W, Rail.Shape.QUADRATIC, 0,
                new ObjectArrayList<>(), 80, 80, false, false, false, false, false, TransportMode.TRAIN);
        Rail ar4 = Rail.newRail(ap3, Angle.E, ap4, Angle.W, Rail.Shape.QUADRATIC, 0,
                new ObjectArrayList<>(), 80, 80, false, false, false, false, false, TransportMode.TRAIN);
        Rail ar5 = Rail.newRail(ap4, Angle.E, ap5, Angle.W, Rail.Shape.QUADRATIC, 0,
                new ObjectArrayList<>(), 80, 80, false, false, false, false, false, TransportMode.TRAIN);
        dAto.rails.add(ar1); dAto.rails.add(ar2); dAto.rails.add(ar3); dAto.rails.add(ar4); dAto.rails.add(ar5);
        dAto.sync();

        EmtraSignalNetwork netAto = new EmtraSignalNetwork(null);
        SignalBoundary bCross = netAto.upsertSignalBox(501L, ap0, ap1, 25.0, true, SignalType.CROSS_SIGNAL, false);
        SignalBoundary bAto = netAto.upsertSignalBox(502L, ap1, ap2, 25.0, true, SignalType.ATO_SIGNAL, false);
        SignalBoundary bOpp = netAto.upsertSignalBox(503L, ap2, ap3, 25.0, false, SignalType.ENTRY_SIGNAL, false);
        SignalBoundary bReEntry = netAto.upsertSignalBox(504L, ap3, ap4, 25.0, true, SignalType.ENTRY_SIGNAL, false);
        netAto.rebuildGroups(dAto);

        check(netAto.getGroup(bAto.getGroup(true)).atoZone,
                "Block directly past ATO_SIGNAL is marked as atoZone");
        check(netAto.getGroup(bOpp.getGroup(true)).atoZone,
                "Block past back-facing opposite-direction boundary inside ATO corridor is also atoZone");
        check(!netAto.getGroup(bReEntry.getGroup(true)).atoZone,
                "Fixed block past downstream facing ENTRY_SIGNAL exits ATO territory (atoZone=false)");

        double l1 = ar1.railMath.getLength(), l2 = ar2.railMath.getLength(), l3 = ar3.railMath.getLength(),
                l4 = ar4.railMath.getLength(), l5 = ar5.railMath.getLength();
        List<Rail> atoRails = List.of(ar1, ar2, ar3, ar4, ar5);
        List<Position> atoNodes = List.of(ap0, ap1, ap2, ap3, ap4, ap5);

        Vehicle leadInAto = signalVehicle(dAto, 7001L, 10.0, atoRails, atoNodes);
        Vehicle follower = signalVehicle(dAto, 7002L, 10.0, atoRails, atoNodes);
        Vehicle blockerInFixed = signalVehicle(dAto, 7003L, 10.0, atoRails, atoNodes);
        var atoPath = leadInAto.vehicleExtraData.immutablePath;

        // Train 1 is inside ATO zone (on ar3/ar4); Train 2 approaches CROSS (501) -> ATO (502) -> MUST PASS!
        netAto.beginTickExplicit(dAto, List.of(leadInAto), v -> l1 + l2 + 15.0);
        double crossToAto = netAto.scout(follower, 20.0, 15.0, l1 + l2 + l3 + l4 + l5, true, false);
        check(crossToAto < 0.0,
                "Follower train passes upstream CROSS -> ATO_SIGNAL even while lead train is already in ATO zone");
        check(netAto.getGroup(bCross.getGroup(true)).reservedByVehicleId == 7002L
                && netAto.getGroup(bAto.getGroup(true)).reservedByVehicleId == 0L,
                "CROSS->ATO reserves pre-ATO junction block without exclusively locking the ATO zone");

        // Follower passing back-facing opposite-direction signal inside ATO zone does NOT stop for lead train ahead in ATO zone
        netAto.beginTickExplicit(dAto, List.of(leadInAto), v -> l1 + l2 + l3 + 10.0);
        double passBackInAto = netAto.scout(follower, l1 + l2 + 20.0, 15.0, l1 + l2 + l3 + l4 + l5, true, false);
        check(passBackInAto < 0.0,
                "Train inside ATO zone passes back-facing opposite-direction signal smoothly MTR-style");

        // Redstone forced-red on ATO_SIGNAL MUST stop approaching trains (both directly and before upstream CROSS)!
        netAto.setSignalBoxPower(502L, true);
        netAto.beginTickExplicit(dAto, List.of(), v -> 0.0);
        double stoppedByForcedAto = netAto.scout(follower, l1 + 15.0, 20.0, l1 + l2 + l3 + l4 + l5, true, false);
        double stoppedAtCrossByForcedAto = netAto.scout(follower, 15.0, 20.0, l1 + l2 + l3 + l4 + l5, true, false);
        netAto.endTick(dAto);
        check(stoppedByForcedAto >= 0.0, "Redstone forced-red on ATO_SIGNAL stops train directly before ATO_SIGNAL");
        check(stoppedAtCrossByForcedAto >= 0.0, "Redstone forced-red on ATO_SIGNAL stops train before upstream CROSS_SIGNAL");
        check(bAto.getState(true) == SignalState.RED, "Redstone forced-red turns ATO_SIGNAL RED (got " + bAto.getState(true) + ")");
        check(bCross.getState(true) == SignalState.RED, "Redstone forced-red on ATO_SIGNAL turns upstream CROSS_SIGNAL RED (got " + bCross.getState(true) + ")");
        netAto.setSignalBoxPower(502L, false);

        // Lead train inside ATO zone approaches downstream facing fixed-block ENTRY_SIGNAL (504) while fixed block ar5 is occupied -> MUST STOP!
        netAto.beginTickExplicit(dAto, List.of(leadInAto, blockerInFixed),
                v -> v.getId() == 7001L ? (l1 + l2 + l3 + 15.0) : (l1 + l2 + l3 + l4 + 15.0));
        double exitAtoBlocked = netAto.scout(leadInAto, l1 + l2 + l3 + 15.0, 20.0, l1 + l2 + l3 + l4 + l5, true, false);
        netAto.endTick(dAto);
        check(exitAtoBlocked >= 0.0 && bReEntry.getState(true) == SignalState.RED && bAto.getState(true) == SignalState.GREEN,
                "Train in ATO zone stops at downstream fixed-block ENTRY_SIGNAL when fixed block ahead is occupied");

        // isPathRangeBlocked skips ATO zones (physical occupancy checks handle alternate platform selection inside ATO zones)
        check(!netAto.isPathRangeBlocked(atoPath, 2, 3, follower.getId()),
                "isPathRangeBlocked does not block alternate platform selection inside an ATO zone");
        check(netAto.isPathRangeBlocked(atoPath, 4, 4, leadInAto.getId()),
                "isPathRangeBlocked still blocks occupied fixed block after exiting ATO zone");

        // 10. Create-style branch signal penalty evaluation: forced-RED, RED, YELLOW, and CLEAR/ATO.
        check(netAto.evaluateBranchSignalPenalty(atoPath, 2, 3, follower.getId()) == EmtraSignalNetwork.BRANCH_PENALTY_CLEAR,
                "evaluateBranchSignalPenalty returns CLEAR for green/ATO branch (ignoring exit-half exit signal)");
        netAto.setSignalBoxPower(502L, true); // force ATO_SIGNAL 502 RED
        netAto.beginTickExplicit(dAto, List.of(), v -> 0.0);
        netAto.endTick(dAto);
        check(netAto.evaluateBranchSignalPenalty(atoPath, 1, 3, follower.getId()) == EmtraSignalNetwork.BRANCH_PENALTY_BLOCKED,
                "evaluateBranchSignalPenalty returns BLOCKED when a facing signal on the branch is redstone forced-RED");
        netAto.setSignalBoxPower(502L, false);

        // 11. Nearby parallel unconnected tracks must receive distinct EdgeGroupColors (never both YELLOW).
        Data dPar = new Data() {};
        Position pp1a = new Position(0, 64, 0), pp1b = new Position(40, 64, 0);
        Position pp2a = new Position(0, 64, 6), pp2b = new Position(40, 64, 6);
        Rail pr1 = Rail.newRail(pp1a, Angle.E, pp1b, Angle.W, Rail.Shape.QUADRATIC, 0,
                new ObjectArrayList<>(), 80, 80, false, false, false, false, false, TransportMode.TRAIN);
        Rail pr2 = Rail.newRail(pp2a, Angle.E, pp2b, Angle.W, Rail.Shape.QUADRATIC, 0,
                new ObjectArrayList<>(), 80, 80, false, false, false, false, false, TransportMode.TRAIN);
        dPar.rails.add(pr1); dPar.rails.add(pr2);
        dPar.sync();
        EmtraSignalNetwork netPar = new EmtraSignalNetwork(null);
        SignalBoundary pb1 = netPar.upsertSignalBox(9101L, pp1a, pp1b, 20.0, true, SignalType.ENTRY_SIGNAL, false);
        SignalBoundary pb2 = netPar.upsertSignalBox(9102L, pp2a, pp2b, 20.0, true, SignalType.ENTRY_SIGNAL, false);
        netPar.rebuildGroups(dPar);
        com.egehew.emtra.signal.EdgeGroupColor c1a = netPar.getGroup(pb1.getGroup(false)).color;
        com.egehew.emtra.signal.EdgeGroupColor c1b = netPar.getGroup(pb1.getGroup(true)).color;
        com.egehew.emtra.signal.EdgeGroupColor c2a = netPar.getGroup(pb2.getGroup(false)).color;
        com.egehew.emtra.signal.EdgeGroupColor c2b = netPar.getGroup(pb2.getGroup(true)).color;
        check(c1a != c1b && c2a != c2b && c1a != c2a && c1a != c2b && c1b != c2a && c1b != c2b,
                "Unconnected parallel tracks 6m apart get 4 distinct EdgeGroupColors (got "
                        + c1a + "," + c1b + "," + c2a + "," + c2b + ")");
    }

    private static void testSingleplayerPauseClock() {
        EmtraPauseState.reset();
        check(!EmtraPauseState.isSingleplayerPaused() && EmtraPauseState.getAccumulatedPausedMillis() == 0L,
                "Pause state starts unpaused with zero accumulated pause time");
        check(EmtraPauseState.getEffectiveNowMillis(100_000L) == 100_000L,
                "Effective clock matches wall clock before any pause");

        // Pause (ESC or F3+ESC) for 10 minutes (600,000 ms):
        check(EmtraPauseState.pollClientPaused(true, 100_000L), "Entering pause activates singleplayerPaused");
        check(EmtraPauseState.isSingleplayerPaused(), "isSingleplayerPaused is true while paused");
        check(EmtraPauseState.getEffectiveNowMillis(400_000L) == 100_000L,
                "Effective Simulator clock stays completely frozen while paused");

        // Unpause at t = 700,000 ms -> 16ms later effective clock only advances by 16ms (ZERO 10-minute catch-up!)
        check(!EmtraPauseState.pollClientPaused(false, 700_000L), "Resuming clears singleplayerPaused");
        check(EmtraPauseState.consumeJustResumedClient() && !EmtraPauseState.consumeJustResumedClient(),
                "Client resume guard fires once to prevent frame delta spike");
        check(EmtraPauseState.getAccumulatedPausedMillis() == 600_000L
                && EmtraPauseState.getEffectiveNowMillis(700_016L) == 100_016L,
                "Resuming after 10-minute pause advances Simulator clock smoothly with zero catch-up burst");

        // Second pause of 5 minutes accumulates cleanly:
        EmtraPauseState.pollClientPaused(true, 800_000L);
        EmtraPauseState.pollClientPaused(false, 1_100_000L);
        check(EmtraPauseState.getAccumulatedPausedMillis() == 900_000L
                && EmtraPauseState.getEffectiveNowMillis(1_100_050L) == 200_050L,
                "Multiple pause/resume cycles accumulate cleanly");

        EmtraPauseState.reset();
        check(!EmtraPauseState.isSingleplayerPaused() && EmtraPauseState.getAccumulatedPausedMillis() == 0L,
                "Reset clears pause clock state cleanly on world switch / disconnect");
    }

    private static final class SignalTestVehicle extends Vehicle {
        SignalTestVehicle(long id, VehicleExtraData extra) {
            super(extra, SIDING, TransportMode.TRAIN, DATA);
            try {
                Field idField = org.mtr.core.generated.data.NameColorDataBaseSchema.class.getDeclaredField("id");
                idField.setAccessible(true);
                idField.setLong(this, id);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        }
        @Override public boolean getIsOnRoute() { return true; }
    }

    private static void testPidsTextBatch() throws Exception {
        final String strDesc = "(Ljava/lang/String;IIIZI)V";
        final String mutDesc = "(Lorg/mtr/mapping/holder/MutableText;IIIZI)V";
        final String ordDesc = "(Lorg/mtr/mapping/holder/OrderedText;IIIZI)V";
        final ClassNode holder = new ClassNode();
        try (var stream = RegressionChecks.class.getResourceAsStream("/org/mtr/mapping/mapper/GraphicsHolder.class")) {
            new ClassReader(Objects.requireNonNull(stream)).accept(holder, 0);
        }
        final Map<String, Integer> originalSizes = new HashMap<>();
        for (final String desc : List.of(strDesc, mutDesc, ordDesc)) {
            final MethodNode original = holder.methods.stream()
                    .filter(method -> method.name.equals("drawText") && method.desc.equals(desc)).findFirst().orElseThrow();
            originalSizes.put(desc, original.instructions.size());
        }
        final MethodNode bridgeStr = new MethodNode(Opcodes.ACC_PUBLIC, "emtra$drawPidsText", strDesc, null, null);
        final MethodNode bridgeMut = new MethodNode(Opcodes.ACC_PUBLIC, "emtra$drawPidsText", mutDesc, null, null);
        final MethodNode bridgeOrd = new MethodNode(Opcodes.ACC_PUBLIC, "emtra$drawPidsText", ordDesc, null, null);
        final MethodNode canBatch = new MethodNode(Opcodes.ACC_PUBLIC, "emtra$canBatchWorldText", "()Z", null, null);
        holder.methods.addAll(List.of(bridgeStr, bridgeMut, bridgeOrd, canBatch));

        check(PidsTextPatch.apply(holder), "Recognize MTR's String, MutableText, and OrderedText drawText methods");

        for (final MethodNode bridge : List.of(bridgeStr, bridgeMut, bridgeOrd)) {
            new Analyzer<>(new BasicVerifier()).analyze(holder.name, bridge);
            final MethodNode original = holder.methods.stream()
                    .filter(method -> method.name.equals("drawText") && method.desc.equals(bridge.desc)).findFirst().orElseThrow();
            check(original.instructions.size() == originalSizes.get(bridge.desc), "Keep MTR's original drawText intact: " + bridge.desc);
            int bufferReads = 0, fontCalls = 0, fallbacks = 0, otherVoidCalls = 0;
            for (AbstractInsnNode insn : bridge.instructions) {
                if (insn instanceof FieldInsnNode field && field.name.equals("vertexConsumerProvider")) bufferReads++;
                if (insn instanceof MethodInsnNode call) {
                    if (call.desc.contains("FFIZLorg/joml/Matrix4f;")) fontCalls++;
                    if (call.owner.equals(holder.name) && call.name.equals("drawText") && call.desc.equals(bridge.desc)) fallbacks++;
                    else if (call.desc.endsWith(")V")) otherVoidCalls++;
                }
            }
            check(bufferReads == 2 && fontCalls == 1, "Use world buffer and original font call for " + bridge.desc);
            check(fallbacks == 1 && otherVoidCalls == 0, "World text skips per-call flush and GUI keeps fallback for " + bridge.desc);
        }

        new Analyzer<>(new BasicVerifier()).analyze(holder.name, canBatch);
        int fieldChecks = 0;
        for (AbstractInsnNode insn : canBatch.instructions) {
            if (insn instanceof FieldInsnNode) fieldChecks++;
        }
        check(fieldChecks == 3, "emtra$canBatchWorldText checks matrixStack, drawContext, and vertexConsumerProvider");
    }

    private static void testJcmCulledSoundPatch() throws Exception {
        final ClassNode renderVehicles = new ClassNode();
        renderVehicles.version = Opcodes.V17;
        renderVehicles.access = Opcodes.ACC_PUBLIC;
        renderVehicles.name = "org/mtr/mod/render/RenderVehicles";
        renderVehicles.superName = "java/lang/Object";

        final MethodNode jcmHandler = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC,
                "handler$zbf000$jsblock$playCulledVehicleMotorSound", "(I)V", null, null);
        final AnnotationNode merged = new AnnotationNode("Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;");
        merged.values = List.of("mixin", "com.lx862.jcm.mixin.mtrpatch.RenderVehiclesMixin");
        jcmHandler.visibleAnnotations = new ArrayList<>(List.of(merged));
        final LabelNode skip = new LabelNode();
        jcmHandler.instructions.add(new VarInsnNode(Opcodes.ILOAD, 0));
        jcmHandler.instructions.add(new JumpInsnNode(Opcodes.IFEQ, skip));
        jcmHandler.instructions.add(new InsnNode(Opcodes.RETURN));
        jcmHandler.instructions.add(skip);
        jcmHandler.instructions.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
        jcmHandler.instructions.add(new InsnNode(Opcodes.RETURN));
        jcmHandler.maxStack = 1;
        jcmHandler.maxLocals = 1;

        final MethodNode unrelated = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC,
                "handler$zbf000$jsblock$hideRidingTrain", "()V", null, null);
        unrelated.visibleAnnotations = new ArrayList<>(List.of(merged));
        unrelated.instructions.add(new InsnNode(Opcodes.RETURN));
        unrelated.maxStack = 0;
        unrelated.maxLocals = 0;

        renderVehicles.methods.add(jcmHandler);
        renderVehicles.methods.add(unrelated);

        check(JcmCulledSoundPatch.apply(renderVehicles), "JcmCulledSoundPatch finds and guards JCM culled motor sound handler");
        new Analyzer<>(new BasicVerifier()).analyze(renderVehicles.name, jcmHandler);
        final int sizeAfterFirst = jcmHandler.instructions.size();
        check(JcmCulledSoundPatch.apply(renderVehicles), "JcmCulledSoundPatch is idempotent");
        check(jcmHandler.instructions.size() == sizeAfterFirst, "Second apply does not duplicate guard instructions");
        check(unrelated.instructions.size() == 1, "Unrelated JCM handlers remain untouched");

        int guardCalls = 0;
        for (AbstractInsnNode insn : jcmHandler.instructions) {
            if (insn instanceof MethodInsnNode call && call.name.equals("handlesCulledMotorSounds")) guardCalls++;
        }
        check(guardCalls == 1, "Guarded handler delegates active check to HiddenVehicleSounds.handlesCulledMotorSounds");
    }

    private static void testJcmPidsCache() {
        JcmPidsCache.clear();
        final Object presetA = new Object();
        final Object presetB = new Object();
        final Route route = new Route(TransportMode.TRAIN, DATA);
        final ObjectArrayList<org.mtr.core.operation.ArrivalResponse> arrivals1 = new ObjectArrayList<>();
        arrivals1.add(new org.mtr.core.operation.ArrivalResponse("Central", 1000L, 1000L, 0L, true, 0L, 6, route, PRIMARY));
        arrivals1.add(new org.mtr.core.operation.ArrivalResponse("Airport", 2000L, 2000L, 0L, true, 1L, 6, route, PRIMARY));

        final String[] custom = new String[]{"", ""};
        final boolean[] hidden = new boolean[]{false, false};
        final List<String> list1 = List.of("comp1", "comp2");

        check(JcmPidsCache.get(presetA, arrivals1, custom, hidden, 0, 0, 120, 60, 2, false) == null,
                "Cold JcmPidsCache returns null");
        JcmPidsCache.put(presetA, arrivals1, custom, hidden, 0, 0, 120, 60, 2, false, list1);
        check(JcmPidsCache.get(presetA, arrivals1, custom, hidden, 0, 0, 120, 60, 2, false) == list1,
                "Warm JcmPidsCache returns exact cached list for identical inputs");
        check(JcmPidsCache.get(presetB, arrivals1, custom, hidden, 0, 0, 120, 60, 2, false) == null,
                "Distinct presets do not collide in JcmPidsCache");

        // Mutating caller's arrays must not silently corrupt the cached entry.
        final String[] customMut = new String[]{"Delay", ""};
        check(JcmPidsCache.get(presetA, arrivals1, customMut, hidden, 0, 0, 120, 60, 2, false) == null,
                "Custom message change invalidates JcmPidsCache on Frame 0");
        final boolean[] hiddenMut = new boolean[]{true, false};
        check(JcmPidsCache.get(presetA, arrivals1, custom, hiddenMut, 0, 0, 120, 60, 2, false) == null,
                "Row hidden change invalidates JcmPidsCache on Frame 0");
        check(JcmPidsCache.get(presetA, arrivals1, custom, hidden, 0, 0, 120, 60, 2, true) == null,
                "hidePlatform toggle invalidates JcmPidsCache on Frame 0");

        // Destination and varying car-count changes invalidate immediately.
        final ObjectArrayList<org.mtr.core.operation.ArrivalResponse> arrivalsDest = new ObjectArrayList<>();
        arrivalsDest.add(new org.mtr.core.operation.ArrivalResponse("Harbor", 1000L, 1000L, 0L, true, 0L, 0, route, PRIMARY));
        arrivalsDest.add(new org.mtr.core.operation.ArrivalResponse("Airport", 2000L, 2000L, 0L, true, 1L, 0, route, PRIMARY));
        check(JcmPidsCache.get(presetA, arrivalsDest, custom, hidden, 0, 0, 120, 60, 2, false) == null,
                "Destination change invalidates JcmPidsCache on Frame 0");

        final VehicleCar dummyCar = new VehicleCar("test_car", 20, 3, 2, 2, 0, 0);
        final ObjectArrayList<VehicleCar> oneCar = new ObjectArrayList<>(List.of(dummyCar));
        final ObjectArrayList<VehicleCar> twoCars = new ObjectArrayList<>(List.of(dummyCar, dummyCar));
        final org.mtr.core.operation.ArrivalResponse a1 = new org.mtr.core.operation.ArrivalResponse("Central", 1000L, 1000L, 0L, true, 0L, 0, route, PRIMARY);
        a1.setCarDetails(oneCar);
        final org.mtr.core.operation.ArrivalResponse a2 = new org.mtr.core.operation.ArrivalResponse("Airport", 2000L, 2000L, 0L, true, 1L, 0, route, PRIMARY);
        a2.setCarDetails(twoCars);
        final ObjectArrayList<org.mtr.core.operation.ArrivalResponse> arrivals2 = new ObjectArrayList<>(List.of(a1, a2));
        check(JcmPidsCache.get(presetA, arrivals2, custom, hidden, 0, 0, 120, 60, 2, false) == null,
                "Varying car count invalidates JcmPidsCache immediately (triggers CycleComponent)");
        JcmPidsCache.clear();
    }

    private static ClassNode readClass(Class<?> type) throws Exception {
        try (var stream = type.getResourceAsStream("/" + type.getName().replace('.', '/') + ".class")) {
            ClassNode node = new ClassNode(); new ClassReader(stream).accept(node, 0); return node;
        }
    }

    private static byte[] writeClass(ClassNode node) {
        ClassWriter writer = new ClassWriter(0); node.accept(writer); return writer.toByteArray();
    }

    private static void testMagicBytecode(Path magicJar) throws Exception {
        EmtraMixinPlugin plugin = new EmtraMixinPlugin();
        Field present = EmtraMixinPlugin.class.getDeclaredField("magicPresent"); present.setAccessible(true); present.set(plugin, true);
        EmtraMixinPlugin magicProvider = new EmtraMixinPlugin();
        present.set(magicProvider, true);
        Field emtraRouting = EmtraMixinPlugin.class.getDeclaredField("emtraRouting"); emtraRouting.setAccessible(true); emtraRouting.set(magicProvider, false);
        check(!plugin.shouldApplyMixin("", "com.egehew.emtra.mixin.DashboardScreenMixin"), "EMTRA menu is hidden when Magic supplies the UI");
        for (String name : List.of("VehicleMixin", "VehicleExtraDataMixin", "VehicleExtraDataSchemaMixin", "SidingMixin",
                "SidingPathFinderAccessor", "RoutePlatformDataMixin", "ArrivalsRequestCompatMixin")) {
            check(plugin.shouldApplyMixin("", "com.egehew.emtra.mixin." + name), "EMTRA routing uses " + name);
            check(!magicProvider.shouldApplyMixin("", "com.egehew.emtra.mixin." + name), "MAGIC routing leaves " + name + " disabled");
        }
        for (String name : List.of("RoutePlatformDataSchemaMixin", "DepotMixin", "DepotSchemaMixin")) {
            check(magicProvider.shouldApplyMixin("", "com.egehew.emtra.mixin." + name), "MAGIC mode preserves saved data through " + name);
        }
        int disabled = 0, redirected = 0;
        try (JarFile jar = new JarFile(magicJar.toFile())) {
            final var magicSignal = jar.getJarEntry("org/justnoone/jme/client/render/RenderMagicSignal.class");
            if (magicSignal != null) {
                ClassNode renderer = new ClassNode();
                try (var stream = jar.getInputStream(magicSignal)) {
                    new ClassReader(stream).accept(renderer, 0);
                }
                Set<String> lampLoops = new HashSet<>();
                for (MethodNode method : renderer.methods) {
                    for (AbstractInsnNode instruction : method.instructions) {
                        if (instruction instanceof MethodInsnNode call && call.name.equals("renderLamp")
                                && call.desc.equals("(Ljava/lang/String;Ljava/lang/String;ZLorg/mtr/mod/render/StoredMatrixTransformations;I)V"))
                            lampLoops.add(method.name);
                    }
                }
                check(lampLoops.equals(Set.of("render", "renderGerman")), "MAGIC uses both supported native lamp loops");
                for (String texture : List.of("red", "green", "yellow", "white", "off"))
                    check(jar.getJarEntry("assets/jme/textures/block/signal_lamp_" + texture + ".png") != null,
                            "MAGIC supplies the requested " + texture + " lens");
            }
            for (String name : List.of("VehicleAlternativePlatformRerouteMixin", "DepotAlternativePlatformMixin", "SidingDivertedArrivalsMixin",
                    "ArrivalsRequestAlternativePlatformMixin", "SidingDynamicPlatformRerouteMixin", "DashboardScreenAlternativePlatformMixin",
                    "SidingFlexibleTimetableMixin", "VehicleExtraDataAlternativePlatformMixin", "VehicleMinimumDwellMixin")) {
                String owner = "org.justnoone.jme.mixin." + name;
                ClassNode node = new ClassNode();
                try (var stream = jar.getInputStream(jar.getJarEntry(owner.replace('.', '/') + ".class"))) {
                    new ClassReader(stream).accept(node, 0);
                }
                // Emulate Mixin's owner metadata and generated handler naming, using the actual installed Magic bytecode.
                for (MethodNode method : node.methods) {
                    if (method.name.startsWith("<")) continue;
                    AnnotationNode annotation = new AnnotationNode("Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;");
                    annotation.values = new ArrayList<>(List.of("mixin", owner));
                    if (method.visibleAnnotations == null) method.visibleAnnotations = new ArrayList<>();
                    method.visibleAnnotations.add(annotation);
                    if (method.name.startsWith("jme$")) method.name = "handler$test$" + method.name;
                }
                byte[] before = writeClass(node);
                magicProvider.postApply("test", node, "test", null);
                check(Arrays.equals(before, writeClass(node)), "MAGIC routing keeps the original bytecode of " + name);
                plugin.postApply("test", node, "test", null);
                boolean unchanged = Arrays.equals(before, writeClass(node));
                if (name.contains("Dashboard") || name.contains("Timetable") || name.contains("ExtraData") || name.contains("MinimumDwell")) {
                    check(unchanged, "Magic UI, flexible timetable and unrelated behavior stay intact: " + name);
                }
                for (MethodNode method : node.methods) {
                    if (method.name.startsWith("handler$") && method.instructions.size() == 1 && method.instructions.getFirst().getOpcode() == Opcodes.RETURN) {
                        disabled++;
                        new Analyzer<>(new BasicVerifier()).analyze(node.name, method);
                    }
                    for (AbstractInsnNode instruction : method.instructions) {
                        if (instruction instanceof MethodInsnNode call && call.owner.equals("com/egehew/emtra/compat/MagicMtrCompat")) {
                            redirected++;
                            check(call.name.equals("getPrimaryPlatformIds"), "Magic siding redirect retains normal startup with a singleton platform");
                            new Analyzer<>(new BasicVerifier()).analyze(node.name, method);
                        }
                    }
                }
            }
        }
        check(disabled == 7, "All seven competing Magic callbacks are disabled (found " + disabled + ")");
        check(redirected == 1, "Magic first-platform selector is replaced exactly once");
    }

    private static void testDoorLoopPatch() throws Exception {
        ClassNode owner = readClass(org.mtr.mod.render.RenderVehicleHelper.class);
        MethodNode method = owner.methods.stream().filter(m -> m.name.equals("canOpenDoors")).findFirst().orElseThrow();
        // Simulate a RETURN injector such as Metropolis. Both the hit and miss must reach it.
        AbstractInsnNode ret = method.instructions.getLast();
        while (ret.getOpcode() != Opcodes.IRETURN) ret = ret.getPrevious();
        MethodInsnNode addon = new MethodInsnNode(Opcodes.INVOKESTATIC, "Addon", "doors", "(Z)Z", false);
        method.instructions.insertBefore(ret, addon);
        check(!MetropolisDoorPatch.apply(owner), "No Metropolis optimization in plain MTR");
        check(DoorLoopPatch.apply(owner), "Recognize MTR's platform scan after addon injections");
        int size = method.instructions.size();
        check(DoorLoopPatch.apply(owner) && method.instructions.size() == size, "Only patch the door loop once");
        new Analyzer<>(new BasicVerifier()).analyze(owner.name, method);
        int begin = -1, hit = -1, scan = -1, capture = -1, write = -1, finish = -1;
        for (AbstractInsnNode i : method.instructions) {
            int index = method.instructions.indexOf(i);
            if (i instanceof JumpInsnNode jump && i.getOpcode() == Opcodes.IFGE && begin >= 0 && scan < 0) {
                hit = method.instructions.indexOf(jump.label);
            }
            if (!(i instanceof MethodInsnNode call)) continue;
            switch (call.name) {
                case "beginMtr" -> begin = index;
                case "getBlockState" -> scan = index;
                case "rememberDoor" -> capture = index;
                case "setDoorValue" -> write = index;
                case "finishMtr" -> finish = index;
            }
        }
        check(begin >= 0 && begin < scan && scan < capture && capture < write, "Record unlocked doors on a normal scan");
        check(write < hit && hit < finish && finish < method.instructions.indexOf(addon)
                && addon.getNext() == ret, "Hits skip the scan but run the original return hooks");
        ClassNode changed = readClass(org.mtr.mod.render.RenderVehicleHelper.class);
        MethodNode other = changed.methods.stream().filter(m -> m.name.equals("canOpenDoors")).findFirst().orElseThrow();
        for (AbstractInsnNode i : other.instructions) {
            if (i instanceof MethodInsnNode call && call.name.equals("setDoorValue")) call.name = "differentDoorUpdate";
        }
        int originalSize = other.instructions.size();
        check(!DoorLoopPatch.apply(changed) && originalSize == other.instructions.size(), "Unknown door update keeps the original loop");
    }

    private static void testPassengerStops() {
        boolean enabled = EmtraClientConfig.RENDER_OPTIMIZATIONS;
        try {
            for (boolean useFastPath : new boolean[]{false, true}) {
                EmtraClientConfig.RENDER_OPTIMIZATIONS = useFastPath;
                List<Integer> seen = new ArrayList<>();
                check(PassengerStops.allMatch(List.of(), stop -> false), "Empty route");
                check(PassengerStops.allMatch(List.of(1, 2), stop -> stop > 0), "All passenger stops");
                check(!PassengerStops.allMatch(List.of(1, 0, 2), stop -> {
                    seen.add(stop);
                    return stop > 0;
                }) && seen.equals(List.of(1, 0)), "Keep FangSu predicate order and short circuit");
            }
        } finally {
            EmtraClientConfig.RENDER_OPTIMIZATIONS = enabled;
        }
    }

    private static void testFangsuDoors(Path path) throws Exception {
        ClassNode stops = new ClassNode();
        try (JarFile jar = new JarFile(path.toFile())) {
            var entry = jar.getJarEntry("com/fangsu/mixin/JcmStopsDataCacheMixin.class");
            if (entry != null) {
                try (var stream = jar.getInputStream(entry)) {
                    new ClassReader(stream).accept(stops, 0);
                }
                check(PassengerStopsPatch.apply(stops), "Recognize the FangSu passenger filter");
                for (MethodNode m : stops.methods) {
                    if (m.name.endsWith("fangsu$alignPassengerInterchanges")) new Analyzer<>(new BasicVerifier()).analyze(stops.name, m);
                }
                check(!PassengerStopsPatch.apply(stops), "Passenger filter only patched once");
            }
        }
        ClassNode owner = new ClassNode();
        try (JarFile jar = new JarFile(path.toFile());
             var stream = jar.getInputStream(jar.getJarEntry("com/fangsu/mixin/TrainMixin.class"))) {
            new ClassReader(stream).accept(owner, 0);
        }
        MethodNode method = owner.methods.stream().filter(m -> m.name.equals("canOpenDoors")).findFirst().orElseThrow();
        check(!MetropolisDoorPatch.apply(owner), "FangSu alone does not enable the Metropolis hook");
        check(DoorLoopPatch.apply(owner), "Recognize FangSu's replacement door scan");
        int patchedSize = method.instructions.size();
        new Analyzer<>(new BasicVerifier()).analyze(owner.name, method);
        int begin = -1, stateReads = 0, firstEntityReads = 0, extraEntityReads = 0, locks = 0, recLocks = 0, recMtr = 0, recAnim = 0, aborts = 0, finishes = 0, updates = 0, metropolis = 0;
        for (AbstractInsnNode current : method.instructions) {
            if (current instanceof MethodInsnNode call) {
                if (call.owner.endsWith("/DoorCheckCache")) {
                    switch (call.name) {
                        case "beginFangsu" -> begin = method.instructions.indexOf(current);
                        case "fangsuState" -> stateReads++;
                        case "fangsuEntity" -> firstEntityReads++;
                        case "rememberFangsuLock" -> recLocks++;
                        case "rememberFangsuMtrDoor" -> recMtr++;
                        case "rememberFangsuAnim" -> recAnim++;
                        case "abortFangsu" -> aborts++;
                        case "finishFangsu" -> finishes++;
                    }
                } else {
                    switch (call.name) {
                        case "getBlockEntity" -> extraEntityReads++;
                        case "isLocked" -> locks++;
                        case "setDoorValue" -> updates++;
                        case "invoke" -> metropolis++;
                    }
                }
            }
        }
        check(begin >= 0 && stateReads == 1 && firstEntityReads == 1 && recLocks == 1 && recMtr == 1 && recAnim == 1
                && aborts == 1 && finishes == 1,
                "FangSu full doorway box cache and read hooks installed cleanly");
        check(extraEntityReads == 2 && locks == 1 && updates == 2 && metropolis == 1,
                "FangSu locks, live block entity reads, both animations and Metropolis reflection remain");
        check(DoorLoopPatch.apply(owner) && method.instructions.size() == patchedSize,
                "Reapplying the FangSu patch is safe");
    }

    private static void testDoorScan() {
        check(DoorScan.lastBlock(2, 6) == 6, "Level train door scan includes the final Y block");
        check(DoorScan.lastBlock(-3.25, 0.75) == 0, "Negative coordinates use floor");
        check(DoorScan.lastBlock(1, Math.nextDown(5.0)) == 4, "Door scan stops before an exact upper edge");
        check(DoorScan.lastBlock(1, Double.POSITIVE_INFINITY) == DoorScan.BYPASS, "Invalid door bounds bypass cache");
        Random random = new Random(819);
        for (int i = 0; i < 20000; i++) {
            double start = (random.nextDouble() - 0.5) * 60000000;
            double end = start + (i % 2 == 0 ? 4 : random.nextDouble() * 12);
            int last = DoorScan.lastBlock(start, end);
            if (last == DoorScan.BYPASS) continue;
            int step = (int)Math.floor(start);
            for (double v = start; v <= end; v++) {
                if (Math.floor(v) != step++) throw new AssertionError("Non-contiguous door scan");
            }
            if (last != step - 1) throw new AssertionError("Door bounds differ from MTR");
        }
    }

    private static void testAutomaticHeads() {
        class BlockSignalLight2Aspect1 {}
        class BlockSignalLight2Aspect4 {}
        class BlockSignalLight3Aspect2 {}
        class BlockSignalLight4Aspect1 {}
        check(SignalHead.detect(new BlockSignalLight2Aspect1()) == SignalHead.BLUE_TWO, "Blue-over-red head");
        check(SignalHead.detect(new BlockSignalLight2Aspect4()) == SignalHead.TWO, "Red-over-green head");
        check(SignalHead.detect(new BlockSignalLight3Aspect2()) == SignalHead.THREE, "Three lamps");
        check(SignalHead.detect(new BlockSignalLight4Aspect1()) == SignalHead.FOUR, "Four lamps");
        check(SignalHead.detect(null) == SignalHead.UNKNOWN && SignalHead.detect(new Object()) == SignalHead.UNKNOWN,
                "Unknown and absent signal add-ons use fallback");
        var old = SignalAspectConfig.createDefaultsForAspects(2, true);
        old.greenSlots[1] = LampColor.GREEN_BLINK;
        var newHead = SignalHead.THREE.adapt(old);
        check(newHead.layoutAspects == 3 && newHead.greenSlots[0] == LampColor.GREEN_BLINK
                && newHead.redSlots[2] == LampColor.RED && newHead.yellowSlots[1] == LampColor.YELLOW,
                "Detected three-lamp layout wins over saved two-lamp settings and keeps blinking");
        check(old.layoutAspects == 2 && old.redSlots[0] == LampColor.RED, "Editing one head leaves shared box state intact");
        old.posOverride = true;
        old.slotXPx[2] = 7;
        check(SignalHead.FOUR.adapt(old).slotXPx[2] == 7, "Hand-placed MTR lamps keep custom positions");
        check(!SignalHead.PT4.adapt(old).posOverride, "MAGIC uses its own lens positions");
        check(SignalHead.magicType("PT4_HEAD") == SignalHead.PT4
                && SignalHead.magicType("PT4") == SignalHead.PT4, "PT4 head and full mast");
        check(SignalHead.magicType("NEW_MODEL") == SignalHead.UNKNOWN, "Unrecognized MAGIC model falls back");
        for (SignalHead head : SignalHead.values()) {
            if (head == SignalHead.UNKNOWN) continue;
            var cfg = head.adapt(SignalAspectConfig.DEFAULT);
            cfg.customEnabled = true;
            var decoded = SignalAspectConfig.fromCompactString(cfg.toCompactString());
            check(decoded.head() == head && decoded.layoutAspects == head.count, "Head persistence " + head);
            for (SignalState state : List.of(SignalState.GREEN, SignalState.YELLOW, SignalState.RED)) {
                var slots = decoded.getSlotsFor(state);
                check(Arrays.stream(slots, 0, head.count).filter(color -> color != LampColor.OFF).count() == 1,
                        "Exactly one default lens lit for " + head + " " + state);
            }
        }
        check(SignalHead.PT4.magicSlot("signal_pt4_head_lamp_2", "red") == 2
                && SignalHead.PT4.magicSlot("signal_pt4_lamp_3", "yellow") == 3, "PT4 indices");
        check(SignalHead.DE_MAIN.magicSlot("", "white") == 3
                && SignalHead.DE_BLOCK.magicSlot("", "white") == 2
                && SignalHead.DE_DISTANT.magicSlot("", "white") == 0, "German white lenses");
        check(SignalHead.DE_DISTANT.adapt(SignalAspectConfig.DEFAULT).redSlots[2] == LampColor.YELLOW,
                "Distant signal shows caution on stop");
        check(SignalHead.DE_BLOCK.adapt(SignalAspectConfig.DEFAULT).yellowSlots[1] == LampColor.GREEN,
                "Block head follows native two-state mapping");
        check(LampColor.RED_BLINK.magicTexture().equals("red") && LampColor.BLUE.magicTexture().equals("white"),
                "Native lamp texture fallback");
    }

    private static void testSignalAspectConfig() throws Exception {
        check(SignalAspectConfig.DEFAULT.isDefault() && SignalAspectConfig.DEFAULT.toCompactString().isEmpty(),
                "Default SignalAspectConfig serializes to empty string");
        check(SignalAspectConfig.fromCompactString("").isDefault() && SignalAspectConfig.fromCompactString(null).isDefault(),
                "Empty or null aspect config decodes to default");

        // User scenario: 3-aspect light where RED (occupied) lights BOTH Yellow (middle) and Red (bottom)
        SignalAspectConfig cfg = SignalAspectConfig.createDefaultsForAspects(3, true);
        cfg.redSlots[1] = SignalAspectConfig.LampColor.YELLOW;
        cfg.redSlots[2] = SignalAspectConfig.LampColor.RED;
        cfg.yellowSlots[1] = SignalAspectConfig.LampColor.YELLOW_BLINK;
        cfg.posOverride = true;
        cfg.zOffsetPx = 1.5F;
        cfg.sizePx = 3.5F;
        cfg.slotXPx[0] = -2.0F;
        cfg.slotYPx[0] = 12.0F;
        cfg.slotXPx[1] = 2.5F;
        cfg.slotYPx[1] = 6.5F;

        String compact = cfg.toCompactString();
        check(compact.startsWith("v1|A:3|") && compact.contains("|R:O,Y,R,O|") && compact.contains("|P:1,1.5,3.5,"),
                "Custom 3-aspect config serializes compactly: " + compact);

        SignalAspectConfig decoded = SignalAspectConfig.fromCompactString(compact);
        check(decoded.customEnabled && decoded.layoutAspects == 3 && decoded.posOverride,
                "Decoded aspect config preserves custom flag, aspect layout, and position override");
        check(decoded.getSlotsFor(SignalState.RED)[1] == SignalAspectConfig.LampColor.YELLOW
                && decoded.getSlotsFor(SignalState.RED)[2] == SignalAspectConfig.LampColor.RED
                && decoded.getSlotsFor(SignalState.RED)[0] == SignalAspectConfig.LampColor.OFF,
                "RED state illuminates both middle YELLOW and bottom RED lamps simultaneously");
        check(decoded.getSlotsFor(SignalState.YELLOW)[1] == SignalAspectConfig.LampColor.YELLOW_BLINK,
                "YELLOW state preserves blinking yellow lamp");
        check(Math.abs(decoded.zOffsetPx - 1.5F) < 1e-4F && Math.abs(decoded.sizePx - 3.5F) < 1e-4F
                && Math.abs(decoded.slotXPx[0] + 2.0F) < 1e-4F && Math.abs(decoded.slotXPx[1] - 2.5F) < 1e-4F
                && Math.abs(decoded.slotYPx[0] - 12.0F) < 1e-4F,
                "Position override X/Y/Z/Size coordinates round-trip accurately");
        check(decoded.toCompactString().equals(compact),
                "Re-serialized aspect config is canonically identical");

        // Blinking cadence
        check(SignalAspectConfig.LampColor.RED_BLINK.isLitAt(0L)
                && !SignalAspectConfig.LampColor.RED_BLINK.isLitAt(500L)
                && SignalAspectConfig.LampColor.RED_BLINK.isLitAt(1000L)
                && !SignalAspectConfig.LampColor.OFF.isLitAt(0L),
                "Blinking lamps alternate cleanly every 500ms while OFF stays unlit");

        // Persistence & snapshot sync through EmtraSignalNetwork
        Data d = new Data() {};
        Position p0 = new Position(0, 64, 0), p30 = new Position(30, 64, 0);
        d.rails.add(straightRail(p0, p30));
        d.sync();
        Path tmpSave = Files.createTempFile("emtra-aspect-test-", ".json");
        try {
            EmtraSignalNetwork net = new EmtraSignalNetwork(tmpSave);
            net.upsertSignalBox(9001L, p0, p30, 10.0, true, SignalType.ENTRY_SIGNAL, "", "", false);
            net.updateSignalBoxSettings(9001L, SignalType.ENTRY_SIGNAL, "", compact);
            net.beginTick(d);
            net.endTick(d);
            check(compact.equals(net.getSnapshot().getBoxState(9001L).aspectConfig),
                    "SignalSnapshot BoxState publishes custom aspectConfig to clients");
            net.saveIfDirty(true);

            EmtraSignalNetwork reloaded = new EmtraSignalNetwork(tmpSave);
            reloaded.load();
            SignalBoundary b = reloaded.getBoundaryForBox(9001L);
            check(b != null && compact.equals(b.getAspectConfig(true)) && b.getAspectConfig(false).isEmpty(),
                    "Custom aspectConfig persists and reloads cleanly in emtra_signals.json");

            // Explicit empty string resets back to default
            reloaded.updateSignalBoxSettings(9001L, SignalType.ENTRY_SIGNAL, "", "");
            check(reloaded.getBoundaryForBox(9001L).getAspectConfig(true).isEmpty(),
                    "Empty aspectConfig resets boundary back to vanilla MTR default");
        } finally {
            Files.deleteIfExists(tmpSave);
        }
    }

    private static void testSidingMufflerConfig() {
        check(!SidingMufflerConfig.DEFAULT.enabled, "Default siding muffler config is disabled (inherits global)");
        check("".equals(SidingMufflerConfig.DEFAULT.encode()), "Default siding muffler config encodes to empty string");
        check(SidingMufflerConfig.DEFAULT.equals(SidingMufflerConfig.decode(null)), "Null decodes to default");
        check(SidingMufflerConfig.DEFAULT.equals(SidingMufflerConfig.decode("")), "Empty decodes to default");
        check(SidingMufflerConfig.DEFAULT.equals(SidingMufflerConfig.decode("garbage;bad=abc")), "Malformed decodes to default");

        // Round-trip per-sound-ID overrides (e.g. motor0.wav, dooropn.wav, loop.wav)
        Map<String, Integer> perSound = new LinkedHashMap<>();
        perSound.put("mtr:abb_sgp_motor0", 20);
        perSound.put("mtr:abb_sgp_motor1", 100);
        perSound.put("mtr:abb_sgp_dooropn", 0);
        perSound.put("mtr:abb_sgp_loop", 35);
        SidingMufflerConfig custom = new SidingMufflerConfig(
                true, true, 63, 40, 20, 75, 800, 250, 90, 80, 10, perSound
        );
        String encoded = custom.encode();
        check(!encoded.isEmpty() && encoded.contains("mtr:abb_sgp_motor0@20"),
                "Per-sound overrides serialize cleanly");
        SidingMufflerConfig decoded = SidingMufflerConfig.decode(encoded);
        check(custom.equals(decoded), "Custom per-sound siding muffler config round-trips cleanly");

        check(decoded.active(false) && decoded.strengthPercent(0) == 63 && decoded.strengthPercent(100) == 63,
                "Advanced muffling ignores global switch and strength");
        check(!SidingMufflerConfig.DEFAULT.active(false) && SidingMufflerConfig.DEFAULT.active(true)
                && SidingMufflerConfig.DEFAULT.strengthPercent(42) == 42, "New sidings follow global controls");
        check(SidingMufflerConfig.decode("v2;en=1;vol=40").strength == 100, "Existing profiles default to full strength");
        check(SidingMufflerConfig.decode("v2;en=1;strength=-9").strength == 0
                && SidingMufflerConfig.decode("v2;en=1;strength=199").strength == 100, "Strength clamps to percent");
        // Exact per-sound matching + fallback resolution
        check(Math.abs(decoded.scaleForOwnSound("mtr:abb_sgp_motor0", SidingMufflerConfig.CATEGORY_MOTOR) - 0.20F) < 1e-5F,
                "Exact sound ID override matches motor0 at 20%");
        check(Math.abs(decoded.scaleForOwnSound("mtr:abb_sgp_dooropn", SidingMufflerConfig.CATEGORY_DOOR) - 0.0F) < 1e-5F,
                "Exact sound ID override disables muffle on dooropn (0%)");
        check(Math.abs(decoded.scaleForOwnSound("mtr:abb_sgp_loop", SidingMufflerConfig.CATEGORY_RUNNING) - 0.35F) < 1e-5F,
                "Exact sound ID override matches loop at 35%");
        check(Math.abs(decoded.scaleForOwnSound("mtr:unlisted_motor", SidingMufflerConfig.CATEGORY_MOTOR) - 1.0F) < 1e-5F,
                "Unlisted motor sound falls back to 100%");
        check(Math.abs(decoded.scaleForOwnSound("fangsu:anons_1", SidingMufflerConfig.CATEGORY_CABIN) - 0.10F) < 1e-5F,
                "Unlisted cabin/script sound falls back to unlistedTrainPercent (10%)");
        check(Math.abs(decoded.scaleForOtherTrains() - 0.90F) < 1e-5F
                && Math.abs(decoded.scaleForWorld() - 0.80F) < 1e-5F,
                "External other-trains and world scales apply cleanly");

        // Clamping out-of-range values & rejecting invalid delimiter tokens
        SidingMufflerConfig clamped = SidingMufflerConfig.decode(
                "v2;en=1;act=0;vol=999;trb=-10;dop=200;fms=99999;dms=-100;othp=150;wldp=-5;unlp=250;snd=mtr:abb_sgp_run@999,mtr:abb_sgp_airzero@-50,bad=id@20"
        );
        check(clamped.enabled && !clamped.muffleActive, "Per-siding muffler can be explicitly disabled");
        check(clamped.volume == 100 && clamped.treble == 0 && clamped.doorOpen == 100,
                "Out-of-range percentages clamp cleanly to [0, 100]");
        check(clamped.fadeMs == 2500 && clamped.doorFadeMs == 0,
                "Out-of-range fade times clamp cleanly");
        check(clamped.otherTrainsPercent == 100 && clamped.worldPercent == 0 && clamped.unlistedTrainPercent == 100,
                "External percentages clamp cleanly");
        check(Integer.valueOf(100).equals(clamped.soundOverrides.get("mtr:abb_sgp_run"))
                && Integer.valueOf(0).equals(clamped.soundOverrides.get("mtr:abb_sgp_airzero"))
                && clamped.soundOverrides.size() == 2,
                "Per-sound percentages clamp and malformed delimiter keys are ignored");

        // withEnabled toggle preserves soundOverrides
        check(custom.withEnabled(false).soundOverrides.equals(perSound)
                && custom.withEnabled(false).withEnabled(true).equals(custom),
                "Toggling enabled preserves configured per-sound overrides");
    }

    private static void testDivertedVehiclePersistence() {
        Data d = new Data() {};
        Position p0 = new Position(0, 64, 0);
        Position p1 = new Position(20, 64, 0);
        Position p2 = new Position(50, 64, 10);
        Rail r1 = Rail.newRail(p0, Angle.E, p1, Angle.W, Rail.Shape.QUADRATIC, 0,
                new org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList<>(), 80, 80, false, false, false, false, false, TransportMode.TRAIN);
        Rail r2 = Rail.newPlatformRail(p1, Angle.E, p2, Angle.W, Rail.Shape.QUADRATIC, 0,
                new org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList<>(), TransportMode.TRAIN);
        d.rails.add(r1);
        d.rails.add(r2);
        d.sync();

        ObjectArrayList<PathData> path = new ObjectArrayList<>();
        path.add(new PathData(r1, 0L, 0L, 0, 0.0, 20.0, p0, Angle.E, p1, Angle.W));
        path.add(new PathData(r2, 999L, 5000L, 1, 20.0, 52.0, p1, Angle.E, p2, Angle.W));

        JsonObject json = new JsonObject();
        DivertedVehicleState.writeEntry(new JsonWriter(json), 123456789L, 1L, 2L, 52.0, path);

        DivertedVehicleState restored = DivertedVehicleState.readEntry(new JsonReader(json));
        check(restored != null, "DivertedVehicleState reads back from serialized entry");
        check(restored.vehicleId == 123456789L && restored.repeatIndex1 == 1L && restored.repeatIndex2 == 2L
                && Math.abs(restored.totalDistance - 52.0) < 1e-6,
                "DivertedVehicleState preserves vehicleId, repeat indices, and totalDistance");
        check(restored.path.size() == 2 && restored.path.get(1).getSavedRailBaseId() == 999L
                && restored.path.get(1).getDwellTime() == 5000L,
                "DivertedVehicleState preserves alternate platform PathData segments");
        check(restored.resolveAndValidate(d, TransportMode.TRAIN),
                "DivertedVehicleState resolves live Rail references when tracks exist");
        check(restored.path.get(0).getRail() != null && restored.path.get(1).getRail() != null,
                "Resolved PathData segments carry non-null Rail instances");

        // Deleting a rail from the world causes validation to fail safely instead of crashing
        Data emptyData = new Data() {};
        DivertedVehicleState missing = DivertedVehicleState.readEntry(new JsonReader(json));
        check(missing != null && !missing.resolveAndValidate(emptyData, TransportMode.TRAIN),
                "DivertedVehicleState safely rejects restored path when rails were removed");

        // Infinite-repeat route with MTR's Double.MAX_VALUE (0,0,0)->(0,0,0) sentinel at repeatIndex2 (Greenfield case!)
        ObjectArrayList<PathData> repeatingPath = new ObjectArrayList<>(path);
        repeatingPath.add(new PathData(new PathData(new JsonReader(new JsonObject())), 52.0, Double.MAX_VALUE));
        JsonObject repJson = new JsonObject();
        DivertedVehicleState.writeEntry(new JsonWriter(repJson), 987654321L, 1L, 2L, 52.0, repeatingPath);
        DivertedVehicleState restoredRep = DivertedVehicleState.readEntry(new JsonReader(repJson));
        check(restoredRep != null && restoredRep.path.size() == 3,
                "DivertedVehicleState preserves repeating sentinel entry across serialization");
        check(restoredRep.resolveAndValidate(d, TransportMode.TRAIN),
                "DivertedVehicleState accepts MTR's Double.MAX_VALUE (0,0,0) repeat sentinel at repeatIndex2");
        check(restoredRep.path.get(0).getRail() != null && restoredRep.path.get(1).getRail() != null
                && restoredRep.path.get(2).getRail() != null,
                "All real segments and the repeating sentinel resolve non-null rails after reload");
        // Removing a real rail in a repeating path still fails validation safely
        DivertedVehicleState missingRep = DivertedVehicleState.readEntry(new JsonReader(repJson));
        check(missingRep != null && !missingRep.resolveAndValidate(emptyData, TransportMode.TRAIN),
                "DivertedVehicleState still rejects repeating path if a real rail was removed");
    }

    private static void testFastOcclusion() {
        // 1. SparseOcclusionCache: visible=1, hidden=2, O(1) epoch reset, out-of-bounds safe
        SparseOcclusionCache cache = new SparseOcclusionCache(128);
        check(cache.getState(10, 20, 30) == 0, "SparseOcclusionCache starts unknown (0)");
        cache.setLastVisible();
        check(cache.getState(10, 20, 30) == 1, "SparseOcclusionCache setLastVisible writes 1");
        check(cache.getState(10, 20, 31) == 0, "Adjacent voxel remains unknown");
        cache.setLastHidden();
        check(cache.getState(10, 20, 31) == 2, "SparseOcclusionCache setLastHidden writes 2");
        cache.setVisible(200, 150, 220);
        cache.setHidden(201, 150, 220);
        check(cache.getState(200, 150, 220) == 1 && cache.getState(201, 150, 220) == 2,
                "SparseOcclusionCache direct setVisible/setHidden across pages");
        check(cache.getState(-1, 0, 0) == 0 && cache.getState(999, 0, 0) == 0,
                "SparseOcclusionCache safely ignores out-of-range coordinates");
        cache.resetCache();
        check(cache.getState(10, 20, 30) == 0 && cache.getState(200, 150, 220) == 0,
                "SparseOcclusionCache O(1) reset clears all previously touched pages");

        // 2. Pillar blocking scenario (mirrors Photo 1 -> Photo 2 stepping out from behind a granite block!)
        // Curved tunnel rail ahead at z = 25..75, curving from x = 0 to x = 30 at y = 50.
        Rail curvedRail = Rail.newRail(
                new Position(0, 50, 25), Angle.S,
                new Position(30, 50, 75), Angle.E,
                Rail.Shape.QUADRATIC, 0,
                new org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList<>(),
                80, 80, false, false, false, false, false, TransportMode.TRAIN);
        FastOcclusionMath.RailSamples samples = FastOcclusionMath.computeRailSamples(curvedRail);
        check(samples.centerPts.length >= 6 && samples.envelopePts.length >= 18,
                "Curved rail precomputes coarse-to-fine centerline and envelope probes");

        // Wide solid pillar / wall directly in front of camera at x=0..6, y=49..56, z=2 blocking view from x=1,z=0,
        // while stepping left to x=-2,z=0 opens a clear sightline around the pillar!
        FastOcclusionMath.VoxelOpaqueSampler pillarWorld = (x, y, z) ->
                z == 2 && x >= 0 && x <= 60 && y >= 48 && y <= 60;

        SparseOcclusionCache opacityCache = new SparseOcclusionCache(128);
        boolean hiddenBehindWall = FastOcclusionMath.isRailVisible(samples, 2.5, 51.6, 0.5, 128, opacityCache, pillarWorld);
        check(!hiddenBehindWall, "Curved rail completely behind solid wall is occluded");

        opacityCache.resetCache();
        boolean visibleAfterSteppingOut = FastOcclusionMath.isRailVisible(samples, -1.5, 51.6, 0.5, 128, opacityCache, pillarWorld);
        check(visibleAfterSteppingOut, "Stepping out around the wall immediately reveals the curved rail");

        // 3. Underground rail below solid 2-block-thick street stays occluded (envelope probes reject opaque target voxels!)
        FastOcclusionMath.VoxelOpaqueSampler undergroundCeiling = (x, y, z) -> y == 52 || y == 53;
        opacityCache.resetCache();
        boolean undergroundVisibleFromStreet = FastOcclusionMath.isRailVisible(samples, 10.5, 55.6, 40.5, 128, opacityCache, undergroundCeiling);
        check(!undergroundVisibleFromStreet, "Underground rail below solid roof stays culled from street above");

        // 4. Open tunnel peeking over a low 1-block parapet (y<=50, top at 51.0) with eye at 50.8:
        //    trackbed centerline (y=50.5) is hidden behind the parapet, while air-checked overhead probe (+2.5m -> y=52.5)
        //    clears y=51.0 at z=20 (50.8 + 1.7 * 1.5/7.0 = 51.16 > 51.0) and stays visible!
        FastOcclusionMath.VoxelOpaqueSampler lowParapet = (x, y, z) -> z == 20 && y <= 50;
        opacityCache.resetCache();
        check(!FastOcclusionMath.isPointVisible(0.5, 50.8, 18.5, 0.5, 50.5, 25.5, false, 0, 50, 18, 128, opacityCache, lowParapet),
                "Trackbed centerline behind 1-block parapet is blocked");
        opacityCache.resetCache();
        boolean visibleOverLowWall = FastOcclusionMath.isRailVisible(samples, 0.5, 50.8, 18.5, 128, opacityCache, lowParapet);
        check(visibleOverLowWall, "Tunnel rail whose upper opening peeks over a low parapet remains visible");

        // 5. Large AABB occlusion (MSD curved catenary / long vehicle): bounded ray budget & accurate behind-wall culling
        int[] queryCount = {0};
        FastOcclusionMath.VoxelOpaqueSampler countedWall = (x, y, z) -> {
            queryCount[0]++;
            return z == 5 && y >= 40 && y <= 70;
        };
        opacityCache.resetCache();
        boolean largeHidden = FastOcclusionMath.isLargeAABBVisible(0, 50, 20, 60, 65, 80, 30.5, 51.6, 0.5, 128, opacityCache, countedWall);
        check(!largeHidden, "Large 60x15x60 AABB behind solid wall is properly culled");
        check(queryCount[0] < 500, "Large hidden 60x15x60 AABB queries <500 voxels (got " + queryCount[0] + ") instead of 50,000+ rays");

        opacityCache.resetCache();
        FastOcclusionMath.VoxelOpaqueSampler windowWall = (x, y, z) ->
                z == 5 && !(x >= 28 && x <= 32 && y >= 50 && y <= 55);
        boolean largeVisibleThroughWindow = FastOcclusionMath.isLargeAABBVisible(0, 50, 20, 60, 65, 80, 30.5, 51.6, 0.5, 128, opacityCache, windowWall);
        check(largeVisibleThroughWindow, "Large AABB visible through a gap/window is detected immediately");

        // 6. Camera-voxel wall-clipping tolerance & air-origin snapping (never un-cull entire world inside a pillar/wall!)
        FastOcclusionMath.VoxelOpaqueSampler onlyCamBlock = (x, y, z) -> x == 0 && y == 51 && z == 0;
        opacityCache.resetCache();
        check(FastOcclusionMath.isPointVisible(0.5, 51.5, 0.5, 0.5, 51.5, 20.5, false, 0, 51, 0, 128, opacityCache, onlyCamBlock),
                "DDA ignores opaque camera start voxel (wall-clipping tolerance)");

        // 6a. Brushing through a 1x1 terracotta pillar reuses lastAir (zero movement, zero full-world un-cull bomb)
        double[] resolved = new double[3];
        FastOcclusionMath.VoxelOpaqueSampler singlePillar = (x, y, z) -> x == 5 && z == 5;
        check(FastOcclusionMath.resolveAirOrigin(5.4, 51.5, 5.5, 0.0, 0.0, 1.0, 4.8, 51.5, 5.5, singlePillar, resolved)
                && Math.abs(resolved[0] - 4.8) < 1e-9 && Math.abs(resolved[1] - 51.5) < 1e-9,
                "Flying through a 1x1 pillar reuses lastAir origin instead of triggering full-world un-cull");

        // 6b. Noclipping inside a 2-block stone tunnel ceiling (y=54..55, street air above at y=56, tunnel air below at y<=53)
        //     looking downward into the tunnel snaps into tunnel air (y < 54), NOT up to street air (y=56):
        //     tunnel rail stays visible, while an unrelated rail behind a sealed wall at z=30 STAYS culled!
        FastOcclusionMath.VoxelOpaqueSampler ceilingAndSealedWall = (x, y, z) -> (y >= 54 && y <= 55) || z == 30;
        check(FastOcclusionMath.resolveAirOrigin(0.5, 55.2, 5.5, 0.0, -0.6, 0.8, Double.NaN, Double.NaN, Double.NaN, ceilingAndSealedWall, resolved)
                && resolved[1] < 54.0,
                "Noclipping inside 2-block tunnel ceiling looking down snaps ray origin into tunnel air (y=" + resolved[1] + ")");
        Rail tunnelRail = Rail.newRail(new Position(0, 50, 10), Angle.S, new Position(0, 50, 25), Angle.N,
                Rail.Shape.QUADRATIC, 0, new ObjectArrayList<>(), 80, 80, false, false, false, false, false, TransportMode.TRAIN);
        Rail sealedRail = Rail.newRail(new Position(0, 50, 35), Angle.S, new Position(0, 50, 50), Angle.N,
                Rail.Shape.QUADRATIC, 0, new ObjectArrayList<>(), 80, 80, false, false, false, false, false, TransportMode.TRAIN);
        opacityCache.resetCache();
        check(FastOcclusionMath.isRailVisible(FastOcclusionMath.computeRailSamples(tunnelRail),
                        resolved[0], resolved[1], resolved[2], 128, opacityCache, ceilingAndSealedWall),
                "Tunnel rail below stone ceiling stays visible from snapped air origin");
        check(!FastOcclusionMath.isRailVisible(FastOcclusionMath.computeRailSamples(sealedRail),
                        resolved[0], resolved[1], resolved[2], 128, opacityCache, ceilingAndSealedWall),
                "Sealed-room rail behind distant wall STAYS culled (no 1300-rail un-cull spike!)");

        // 6c. Deeply buried camera (> 3 blocks inside solid rock, no recent lastAir) returns false -> freeze visibility
        FastOcclusionMath.VoxelOpaqueSampler solidRock = (x, y, z) -> true;
        check(!FastOcclusionMath.resolveAirOrigin(0.5, 20.5, 0.5, 0.0, 0.0, 1.0, Double.NaN, Double.NaN, Double.NaN, solidRock, resolved),
                "Deeply buried camera reports buried (false) so callers freeze state instead of un-culling world");

        FastOcclusionMath.VoxelOpaqueSampler deepRoof = (x, y, z) -> y >= 54 || z == 30;
        opacityCache.resetCache();
        check(FastOcclusionMath.isRailVisibleFromSolid(FastOcclusionMath.computeRailSamples(tunnelRail),
                        0.5, 62.5, 5.5, 128, opacityCache, deepRoof),
                "Noclip sees tunnel rails from deep inside the roof without entering tunnel air");
        check(!FastOcclusionMath.isRailVisibleFromSolid(FastOcclusionMath.computeRailSamples(sealedRail),
                        0.5, 55.5, 5.5, 128, null, deepRoof),
                "A second wall occludes the next cavern after the ray reaches air");
        check(!FastOcclusionMath.isRailVisibleFromSolid(FastOcclusionMath.computeRailSamples(tunnelRail),
                        0.5, 62.5, 5.5, 128, null, solidRock),
                "No first cavity means no mass un-cull of buried tracks");
        check(!FastOcclusionMath.isRailVisible(FastOcclusionMath.computeRailSamples(tunnelRail),
                        0.5, 57.5, 5.5, 128, null, ceilingAndSealedWall),
                "Returning to street air restores ordinary roof occlusion");

        // 7. Narrow 1-block slit between pillars keeps nearby rails & long trains visible (no pillar flicker)
        Rail longStraight = Rail.newRail(new Position(0, 50, 12), Angle.E, new Position(80, 50, 12), Angle.W,
                Rail.Shape.QUADRATIC, 0, new ObjectArrayList<>(), 80, 80, false, false, false, false, false, TransportMode.TRAIN);
        FastOcclusionMath.RailSamples longSamples = FastOcclusionMath.computeRailSamples(longStraight);
        FastOcclusionMath.VoxelOpaqueSampler pillarSlit = (x, y, z) -> z == 6 && x != 31;
        opacityCache.resetCache();
        check(FastOcclusionMath.isRailVisible(longSamples, 31.5, 51.6, 4.5, 128, opacityCache, pillarSlit),
                "Fine slit fallback keeps nearby rail visible through 1-block gap between pillars");
        opacityCache.resetCache();
        check(FastOcclusionMath.isLargeAABBVisible(0, 50, 11, 80, 54, 14, 31.5, 51.6, 4.5, 128, opacityCache, pillarSlit),
                "Fine slit fallback keeps long vehicle visible through 1-block gap between pillars");

        // 7b. Exact Greenfield 412 m straight tunnel rail behind periodic terracotta pillars + continuous y=50 sandstone curb:
        //     must stay visible from adjacent track (x=574.5, y=51.62, z=-1303.0), while a solid continuous wall or
        //     buried stone roof still culls it cleanly.
        Rail tunnel412 = Rail.newRail(new Position(579, 49, -1289), Angle.N, new Position(579, 49, -1701), Angle.S,
                Rail.Shape.QUADRATIC, 0, new ObjectArrayList<>(), 80, 80, false, false, false, false, false, TransportMode.TRAIN);
        FastOcclusionMath.RailSamples tunnel412Samples = FastOcclusionMath.computeRailSamples(tunnel412);
        // Continuous curb at x=576 y=50; 1-block terracotta pillars every 4 blocks at y=50..53; tunnel ceiling at y=54; floor at y=48.
        FastOcclusionMath.VoxelOpaqueSampler curbAndPillars = (x, y, z) ->
                y <= 48 || y >= 54 || (x == 576 && (y == 50 || Math.floorMod(z, 4) != 0));
        opacityCache.resetCache();
        check(FastOcclusionMath.isRailVisible(tunnel412Samples, 574.5, 51.62, -1303.0, 128, opacityCache, curbAndPillars),
                "412 m tunnel rail stays visible across y=50 curb and narrow pillar gaps");
        // Solid wall along x=576 (no gaps at all) MUST cull the adjacent 412 m rail.
        FastOcclusionMath.VoxelOpaqueSampler solidDivider = (x, y, z) -> y <= 48 || y >= 54 || x == 576;
        opacityCache.resetCache();
        check(!FastOcclusionMath.isRailVisible(tunnel412Samples, 574.5, 51.62, -1303.0, 128, opacityCache, solidDivider),
                "412 m tunnel rail behind solid continuous wall stays culled");
        // Standing on street surface (y=56.6) above solid ceiling (y=52..54) MUST NOT see underground 412 m rail (even via y+2.15 probe).
        FastOcclusionMath.VoxelOpaqueSampler buriedUnderStreet = (x, y, z) -> y >= 51 && y <= 54;
        opacityCache.resetCache();
        check(!FastOcclusionMath.isRailVisible(tunnel412Samples, 574.5, 56.62, -1303.0, 128, opacityCache, buriedUnderStreet),
                "Underground 412 m rail stays strictly culled from street above solid roof");

        // 8. Temporal cull hysteresis: instant reveal, keeps visible across brief pillar shadow, culls after grace window
        long grace = FastOcclusionMath.DEFAULT_CULL_HYSTERESIS_NANOS;
        long t0 = 1_000_000_000L;
        check(FastOcclusionMath.shouldRenderAfterHysteresis(false, true, 0L, t0, grace),
                "Hysteresis reveals hidden object immediately on first visible result");
        check(FastOcclusionMath.shouldRenderAfterHysteresis(true, false, t0, t0 + 100_000_000L, grace),
                "Hysteresis keeps visible object rendered across brief 100ms pillar pass");
        check(!FastOcclusionMath.shouldRenderAfterHysteresis(true, false, t0, t0 + grace, grace),
                "Hysteresis culls object once occluded continuously past grace window");
        check(!FastOcclusionMath.shouldRenderAfterHysteresis(false, false, t0, t0 + 50_000_000L, grace),
                "Hysteresis keeps already-hidden object culled");
    }

    private static void testSeatFloorSafeguard() {
        // R160 / R68: floor at 16.625/16 = 1.0390625, flat SEAT plate at exact floor height -> lifted by +0.4 blocks
        double r160FloorY = 16.625 / 16.0;
        double[] r160Floors = {-1.375, r160FloorY, -7.225, 1.375, 6.6};
        double r160Resolved = VehicleSeatMath.resolveSeatTopY(-1.0, r160FloorY, 0.0, r160Floors);
        check(Math.abs(r160Resolved - (r160FloorY + 0.4)) < 1e-6,
                "Flat floor-level SEAT (R160/R68) lifts to floorY + 0.4 blocks");

        // ABB: floor at 0.0, seat_markers maxY at 8.18555/16 = 0.5116 -> untouched
        double[] abbFloors = {-1.25, 0.0, -4.0, 1.25, 4.0};
        double abbSeatY = 8.18555 / 16.0;
        check(Math.abs(VehicleSeatMath.resolveSeatTopY(0.6, abbSeatY, 1.4, abbFloors) - abbSeatY) < 1e-6,
                "Properly elevated ABB seat stays untouched");

        // SD160: floor at 0.0, seat_p maxY at 7/16 = 0.4375 -> untouched
        double sdSeatY = 7.0 / 16.0;
        check(Math.abs(VehicleSeatMath.resolveSeatTopY(0.7, sdSeatY, 0.0, abbFloors) - sdSeatY) < 1e-6,
                "Properly elevated SD160 seat stays untouched");

        // Double-decker: lower deck at 0.5, upper deck at 3.0
        double[] doubleDecker = {
                -1.2, 0.5, -6.0, 1.2, 6.0,
                -1.2, 3.0, -6.0, 1.2, 6.0
        };
        check(Math.abs(VehicleSeatMath.resolveSeatTopY(0.8, 0.5, 0.0, doubleDecker) - 0.9) < 1e-6,
                "Double-decker lower flat seat lifts to lower floor + 0.4");
        check(Math.abs(VehicleSeatMath.resolveSeatTopY(0.8, 1.0, 0.0, doubleDecker) - 1.0) < 1e-6,
                "Double-decker lower elevated seat stays untouched");
        check(Math.abs(VehicleSeatMath.resolveSeatTopY(0.8, 3.0, 0.0, doubleDecker) - 3.4) < 1e-6,
                "Double-decker upper flat seat lifts to upper floor + 0.4");
        check(Math.abs(VehicleSeatMath.resolveSeatTopY(0.8, 3.5, 0.0, doubleDecker) - 3.5) < 1e-6,
                "Double-decker upper elevated seat stays untouched");

        // Split-level low-floor tram: low middle floor (z=-4..4, y=0.35), high end bogie floor (z=8..14, y=0.90)
        double[] lowFloorTram = {
                -1.2, 0.35, -4.0, 1.2, 4.0,
                -1.2, 0.90, 8.0, 1.2, 14.0
        };
        check(Math.abs(VehicleSeatMath.resolveSeatTopY(0.9, 0.85, 0.0, lowFloorTram) - 0.85) < 1e-6,
                "Low-floor tram elevated seat (y=0.85) is NOT mis-matched to distant high-floor end deck (y=0.90)");
        check(Math.abs(VehicleSeatMath.resolveSeatTopY(0.9, 0.35, 0.0, lowFloorTram) - 0.75) < 1e-6,
                "Low-floor tram flat seat on low deck lifts to 0.35 + 0.4");

        // Empty floor array fallback returns raw seatMaxY safely
        check(Math.abs(VehicleSeatMath.resolveSeatTopY(0.0, 1.0, 0.0, new double[0]) - 1.0) < 1e-6,
                "Empty floor array leaves seatMaxY unchanged");
    }

    private static void testRemoteVehicleRiderFixes() throws Exception {
        // 1. Seat base matching for remote riders
        double floorY = 1.0;
        double seatTopY = VehicleSeatMath.resolveSeatTopY(0.8, 1.0, 2.0, new double[]{-1.5, floorY, -10.0, 1.5, 10.0});
        double seatBaseY = seatTopY - 0.72; // 1.4 - 0.72 = 0.68
        check(VehicleRiderMath.matchesSeatBase(0.8, seatBaseY, 2.0, 0.8, seatBaseY, 2.0),
                "Exact remote seat coordinates match seat base");
        check(VehicleRiderMath.matchesSeatBase(0.85, seatBaseY + 0.02, 1.97, 0.8, seatBaseY, 2.0),
                "Small float/serialization offset still matches remote seat base");
        check(!VehicleRiderMath.matchesSeatBase(0.8, floorY, 2.0, 0.8, seatBaseY, 2.0),
                "Standing passenger at floor height (0.32m above seat base) does not trigger seated pose");
        check(!VehicleRiderMath.matchesSeatBase(0.0, seatBaseY, 2.0, 0.8, seatBaseY, 2.0),
                "Passenger in a different seat across the aisle does not match");

        // 2. Car-local tick step calculation for remote players
        VehicleRiderMath.TickSample sample = new VehicleRiderMath.TickSample();
        check(VehicleRiderMath.computeRemoteTickStep(sample, 0, 0.5, 2.0, false) == 0.0F,
                "First tick initializes car-local sample without a walk spike");
        check(VehicleRiderMath.computeRemoteTickStep(sample, 0, 0.5, 2.0, false) == 0.0F,
                "Stationary passenger inside a moving train yields 0 walk animation speed");
        check(VehicleRiderMath.computeRemoteTickStep(sample, 0, 0.5002, 2.0002, false) == 0.0F,
                "Sub-millimeter noise is treated as stationary");
        float walkStep = VehicleRiderMath.computeRemoteTickStep(sample, 0, 0.5002, 2.2002, false);
        check(Math.abs(walkStep - 0.2F) < 1e-4F,
                "Walking inside car yields exact car-local step distance (got " + walkStep + ")");
        float clampedStep = VehicleRiderMath.computeRemoteTickStep(sample, 0, 0.5, 5.0, false);
        check(Math.abs(clampedStep - (float) VehicleRiderMath.MAX_STEP_DISTANCE) < 1e-5F,
                "Large car-local jump clamps to MAX_STEP_DISTANCE");
        float gangwayStep = VehicleRiderMath.computeRemoteTickStep(sample, 1, 0.5, -8.0, false);
        check(Math.abs(gangwayStep - VehicleRiderMath.GANGWAY_STEP_DISTANCE) < 1e-5F,
                "Crossing gangway between cars produces smooth walking step instead of car-length spike");
        check(VehicleRiderMath.computeRemoteTickStep(sample, 1, 1.0, -7.0, true) == 0.0F,
                "Seated remote player yields 0 walk speed even while interpolating into the seat");
        check(VehicleRiderMath.computeRemoteTickStep(sample, 1, 1.0, -7.0, false) == 0.0F,
                "Standing back up from seat resumes from seat position without a spike");

        // 3. RemotePlayerRidePatch applies cleanly across SRG, Mojmap, Intermediary, and Yarn
        String[][] flavors = {
                {"net/minecraft/client/player/RemotePlayer", "m_8119_", "m_8107_", "m_267651_", "m_267689_", "m_20148_", "m_20185_", "f_19854_"},
                {"net/minecraft/client/player/RemotePlayer", "tick", "aiStep", "calculateEntityAnimation", "updateWalkAnimation", "getUUID", "getX", "xo"},
                {"net/minecraft/class_745", "method_5773", "method_6007", "method_29242", "method_48565", "method_5667", "method_23317", "field_6014"},
                {"net/minecraft/client/network/OtherClientPlayerEntity", "tick", "tickMovement", "updateLimbs", "updateLimbs", "getUuid", "getX", "prevX"}
        };
        for (String[] f : flavors) {
            ClassNode cn = new ClassNode();
            cn.version = Opcodes.V17;
            cn.access = Opcodes.ACC_PUBLIC;
            cn.name = f[0];
            cn.superName = "java/lang/Object";

            MethodNode aiStep = new MethodNode(Opcodes.ACC_PUBLIC, f[2], "()V", null, null);
            aiStep.instructions.add(new InsnNode(Opcodes.RETURN));
            aiStep.maxStack = 1;
            aiStep.maxLocals = 1;
            cn.methods.add(aiStep);

            MethodNode tick = new MethodNode(Opcodes.ACC_PUBLIC, f[1], "()V", null, null);
            tick.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            tick.instructions.add(new InsnNode(Opcodes.ICONST_0));
            tick.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, f[0], f[3], "(Z)V", false));
            tick.instructions.add(new InsnNode(Opcodes.RETURN));
            tick.maxStack = 2;
            tick.maxLocals = 1;
            cn.methods.add(tick);

            check(RemotePlayerRidePatch.apply(cn), "RemotePlayerRidePatch applies to " + f[0] + " (" + f[1] + ")");
            check(RemotePlayerRidePatch.apply(cn), "RemotePlayerRidePatch is idempotent for " + f[0]);

            boolean hasSync = false, hasWalkCall = false, hasMotionTick = false;
            for (AbstractInsnNode insn : aiStep.instructions) {
                if (insn instanceof FieldInsnNode fi && fi.getOpcode() == Opcodes.PUTFIELD && f[7].equals(fi.name)) {
                    hasSync = true;
                }
            }
            for (AbstractInsnNode insn : tick.instructions) {
                if (insn instanceof MethodInsnNode mi) {
                    if (f[4].equals(mi.name) && "(F)V".equals(mi.desc)) hasWalkCall = true;
                    if ("com/egehew/emtra/render/VehicleRiderMotion".equals(mi.owner) && "tickRemotePlayer".equals(mi.name)) hasMotionTick = true;
                }
            }
            check(hasSync, "aiStep syncs xo/yo/zo for " + f[0]);
            check(hasWalkCall && hasMotionTick, "tick redirects walk animation via VehicleRiderMotion for " + f[0]);

            // Verify bytecode stack safety with ASM BasicVerifier
            Analyzer<org.objectweb.asm.tree.analysis.BasicValue> verifier = new Analyzer<>(new BasicVerifier());
            verifier.analyze(cn.name, aiStep);
            verifier.analyze(cn.name, tick);
        }

        ClassNode unrelated = new ClassNode();
        unrelated.name = "com/example/NotRemotePlayer";
        check(!RemotePlayerRidePatch.apply(unrelated), "RemotePlayerRidePatch ignores unrelated classes");

        // 4. VehicleSeatPosePatch zeros limb swing AND ORs riding flag cleanly
        ClassNode model = new ClassNode();
        model.version = Opcodes.V17;
        model.access = Opcodes.ACC_PUBLIC;
        model.name = "net/minecraft/client/model/HumanoidModel";
        model.superName = "java/lang/Object";
        MethodNode setupAnim = new MethodNode(Opcodes.ACC_PUBLIC, "m_6973_", "(Ljava/lang/Object;FFFFF)V", null, null);
        setupAnim.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        setupAnim.instructions.add(new FieldInsnNode(Opcodes.GETFIELD, model.name, "f_102609_", "Z"));
        setupAnim.instructions.add(new InsnNode(Opcodes.POP));
        setupAnim.instructions.add(new InsnNode(Opcodes.RETURN));
        setupAnim.maxStack = 1;
        setupAnim.maxLocals = 7;
        model.methods.add(setupAnim);
        check(VehicleSeatPosePatch.apply(model), "VehicleSeatPosePatch applies to HumanoidModel.setupAnim");
        int isSeatedCalls = 0;
        boolean zeroesLimbSwing = false;
        for (AbstractInsnNode insn : setupAnim.instructions) {
            if (insn instanceof MethodInsnNode mi && "com/egehew/emtra/render/VehicleSeats".equals(mi.owner)
                    && "isSeatedPlayer".equals(mi.name)) {
                isSeatedCalls++;
            }
            if (insn instanceof VarInsnNode vi && vi.getOpcode() == Opcodes.FSTORE && vi.var == 3) {
                zeroesLimbSwing = true;
            }
        }
        check(isSeatedCalls == 2 && zeroesLimbSwing,
                "VehicleSeatPosePatch both zeroes limbSwingAmount and ORs riding for seated players");
        new Analyzer<>(new BasicVerifier()).analyze(model.name, setupAnim);
    }

    private static void testVehicleStopSmoothing() {
        check(VehicleStopSmoothing.computeSmoothStep(16L, 0.0, 0.25, 0.15) == 0.0,
                "Stop smoothing stays frozen while doors are open");
        check(VehicleStopSmoothing.computeSmoothStep(0L, 0.0, 0.0, 0.15) == 0.0,
                "Stop smoothing returns 0 for non-positive elapsed time");
        check(Math.abs(VehicleStopSmoothing.computeSmoothStep(16L, 0.0, 0.0, 0.0015) - 0.0015) < 1e-9,
                "Sub-2mm residual snaps cleanly without lingering");
        check(Math.abs(VehicleStopSmoothing.computeSmoothStep(16L, 0.0, 0.0, 3.5) - 3.5) < 1e-9,
                "Genuine warp (> 2m) snaps immediately");

        // At speed == 0 with 0.20m drift, MTR snapped in 1 frame; VehicleStopSmoothing eases smoothly over frames.
        double stopStep = VehicleStopSmoothing.computeSmoothStep(16L, 0.0, 0.0, 0.20);
        check(stopStep > 0.005 && stopStep < 0.04,
                "Stop smoothing avoids single-frame teleport at speed == 0 (step=" + stopStep + ")");
        double rem = 0.20;
        for (int frame = 0; frame < 40; frame++) {
            double s = VehicleStopSmoothing.computeSmoothStep(16L, 0.0, 0.0, rem);
            rem = Math.max(0.0, rem - s);
        }
        check(rem == 0.0, "Stop smoothing converges cleanly to zero residual within ~640ms (rem=" + rem + ")");

        // Reverse adjustment while moving forward must not exceed 0.6 * speed * dt (never rolls backward).
        double revStep = VehicleStopSmoothing.computeSmoothStep(16L, 0.0005, 0.0, -0.20);
        check(revStep <= 16.0 * 0.0005 * VehicleStopSmoothing.MOVING_REVERSE_SPEED_RATIO + 1e-9,
                "Reverse adjustment while braking never pulls train backward (revStep=" + revStep + ")");

        // Cruise speed retains MTR's speed / 10.0 catch-up rate.
        double cruiseStep = VehicleStopSmoothing.computeSmoothStep(16L, 0.025, 0.0, 0.15);
        check(Math.abs(cruiseStep - 16.0 * (0.025 / 10.0)) < 1e-9,
                "Cruise speed preserves MTR speed/10 smoothing rate");
    }

    private static void testDoorClosingReservationLock() {
        check(!EmtraSignalNetwork.shouldReserveOnScout(false, false, 0L, -1),
                "Never reserves when reserveRail is false");
        check(EmtraSignalNetwork.shouldReserveOnScout(true, false, 0L, -1),
                "Moving vehicle reserves forward signals");
        check(EmtraSignalNetwork.shouldReserveOnScout(true, true, 0L, -1),
                "Stopped vehicle with doorCooldown == 0 reserves forward signals");
        check(!EmtraSignalNetwork.shouldReserveOnScout(true, true, 4200L, 1),
                "Dwelling vehicle with open doors must NOT reserve forward switches");
        check(!EmtraSignalNetwork.shouldReserveOnScout(true, true, 4200L, -1),
                "Vehicle held by driver doorOverride (doorCooldown == 4200) must NOT reserve forward switches");
        check(EmtraSignalNetwork.shouldReserveOnScout(true, true, 4150L, -1),
                "Departing vehicle actively closing doors (doorCooldown < 4200, doorMultiplier <= 0) reserves exit path");
        check(EmtraSignalNetwork.shouldReserveOnScout(true, true, 50L, -1),
                "Departing vehicle near end of doorCooldown reserves exit path");
        check(!EmtraSignalNetwork.shouldReserveOnScout(true, true, 2000L, 1),
                "Stopped vehicle with doors reopening must NOT reserve exit path");
        check(EmtraSignalNetwork.shouldReserveOnScout(true, true, 4200L, 1, true),
                "First automatic close command locks the exit before the next vehicle simulates");
        check(!EmtraSignalNetwork.shouldReserveOnScout(false, true, 4200L, 1, true),
                "Physical blockage prevents a departure reservation on the first close tick");
        check(!EmtraSignals.hasActiveSimulators(),
                "Headless environment reports no active simulators before simulator startup");
    }

    private static void testSaveReloadClockAndLargeTickSignals() throws Exception {
        // 1. Offline singleplayer save-reload clock alignment absorbs multi-hour gaps cleanly.
        EmtraPauseState.reset();
        check(EmtraPauseState.alignToSavedMillis(0L, 10_000_000L) == Long.MIN_VALUE,
                "Brand-new world (savedMillis == 0) does not alter simulation clock");
        check(!EmtraPauseState.isClockAlignedForWorld(), "Clock remains unaligned for brand-new world");

        final long savedAt = 1_700_000_000_000L;
        final long reopenedAt = savedAt + 7_140_000L; // 1h59m offline (same as MTR >1h clearVehicles threshold)
        final long absorbed = EmtraPauseState.alignToSavedMillis(savedAt, reopenedAt);
        check(absorbed == 7_140_000L, "alignToSavedMillis absorbs exact 1h59m offline gap");
        check(EmtraPauseState.isClockAlignedForWorld(), "Clock is marked aligned for this world");
        check(EmtraPauseState.getEffectiveNowMillis(reopenedAt) == savedAt,
                "First tick after reopening sees 0ms diff (zero catch-up, zero clearVehicles wipe)");
        check(EmtraPauseState.getEffectiveNowMillis(reopenedAt + 50L) == savedAt + 50L,
                "Simulation clock advances normally 1:1 after reload");
        // Second call (e.g. from the_end / the_nether) does not overwrite the overworld alignment.
        check(EmtraPauseState.alignToSavedMillis(savedAt + 5L, reopenedAt + 5L) == Long.MIN_VALUE,
                "Subsequent dimensions keep the world's aligned virtual clock");
        // Pausing after reload still accumulates cleanly on top of offline gap.
        EmtraPauseState.pollClientPaused(true, reopenedAt + 1000L);
        check(EmtraPauseState.getEffectiveNowMillis(reopenedAt + 60_000L) == savedAt + 1000L,
                "Singleplayer ESC pause freezes clock on top of offline-aligned baseline");
        EmtraPauseState.pollClientPaused(false, reopenedAt + 61_000L);
        check(EmtraPauseState.getEffectiveNowMillis(reopenedAt + 61_000L) == savedAt + 1000L,
                "Unpausing resumes seamlessly from exact pre-pause millisecond");
        EmtraPauseState.reset();

        // 2. Step-guard distance protects signals during MTR's 1000ms catch-up ticks while preserving normal 50ms behavior.
        final double guard50ms = EmtraSignalNetwork.computeStepGuardDistance(0.020, 0.000001, 50L);
        check(guard50ms > 3.0 && guard50ms < 6.0,
                "Normal 50ms tick step guard stays under 6m entry reservation limit (got " + guard50ms + ")");
        final double guard1000ms = EmtraSignalNetwork.computeStepGuardDistance(0.025, 0.000002, 1000L);
        check(guard1000ms >= 28.0,
                "1000ms catch-up tick at 25m/s expands step guard past full 1s travel distance (got " + guard1000ms + ")");
        check(EmtraSignalNetwork.computeStepGuardDistance(0.0, 0.0, 1000L) == 0.0,
                "Zero speed and zero acceleration yield 0 step guard");
        check(EmtraSignalNetwork.computeStepGuardDistance(0.025, 0.000002, 0L) == 0.0,
                "Zero tick delta yields 0 step guard");

        // 3. Large-tick (1000ms) scout reserves a signal 10m ahead so a second train in the same tick stops cleanly.
        final Data sigData = new Data() {};
        final Position p0 = new Position(0, 0, 0);
        final Position p1 = new Position(50, 0, 0);
        final Position p2 = new Position(100, 0, 0);
        final Rail r1 = Rail.newRail(p0, Angle.E, p1, Angle.W, Rail.Shape.QUADRATIC, 0, new ObjectArrayList<>(), 80, 80, false, false, true, false, false, TransportMode.TRAIN);
        final Rail r2 = Rail.newRail(p1, Angle.E, p2, Angle.W, Rail.Shape.QUADRATIC, 0, new ObjectArrayList<>(), 80, 80, false, false, true, false, false, TransportMode.TRAIN);
        sigData.rails.add(r1);
        sigData.rails.add(r2);
        sigData.sync();

        final Path tempFile = Files.createTempFile("emtra-sig-test-", ".json");
        try {
            final EmtraSignalNetwork net = new EmtraSignalNetwork(tempFile);
            net.upsertSignalBox(1001L, p0, p1, 20.0, true, SignalType.CROSS_SIGNAL, false);
            net.upsertSignalBox(1002L, p1, p2, 10.0, true, SignalType.ENTRY_SIGNAL, false);

            final PathData pd1 = new PathData(r1, 0, 0, 0, 0, r1.railMath.getLength(), p0, Angle.E, p1, Angle.W);
            final PathData pd2 = new PathData(r2, 0, 0, 0, r1.railMath.getLength(), r1.railMath.getLength() + r2.railMath.getLength(), p1, Angle.E, p2, Angle.W);
            final ObjectArrayList<PathData> trainPath = new ObjectArrayList<>(List.of(pd1, pd2));
            PathData.writePathCache(trainPath, sigData, TransportMode.TRAIN);

            final Siding sigSiding = new Siding(p0, p1, 10, TransportMode.TRAIN, sigData);
            final LargeTickTestVehicle v1 = new LargeTickTestVehicle(101L, sigSiding, sigData, trainPath, 4.0, 0.025);
            final LargeTickTestVehicle v2 = new LargeTickTestVehicle(102L, sigSiding, sigData, trainPath, 2.0, 0.025);

            // Simulate a 1000ms tick: v1 is 16m before CROSS_SIGNAL (at 20.0) moving at 25m/s (> normal 12m chain cap!).
            // Without step-guard scaling, v1 would NOT reserve the chain and v2 would ALSO get GREEN in the same tick!
            net.beginTick(sigData, 1000L);
            net.beginTickExplicit(sigData, List.of(v1, v2), v -> ((LargeTickTestVehicle) v).prog);
            final double dist1 = net.scout(v1, v1.prog, 15.0, 100.0, true, false);
            check(dist1 < 0.0, "First train clears CROSS_SIGNAL and reserves chain across 1000ms step");
            final double dist2 = net.scout(v2, v2.prog, 15.0, 100.0, true, false);
            check(dist2 >= 0.0, "Second train in the SAME 1000ms tick is blocked by first train's reservation (dist2=" + dist2 + ")");
            check(net.getActiveReservationCount() >= 2, "Chain reservation holds both intermediate and exit blocks");

            // 4. Chain reservations persist across emtra_signals.json save/load and re-lock blocks on reload!
            net.saveIfDirty(true);
            final EmtraSignalNetwork reloaded = new EmtraSignalNetwork(tempFile);
            reloaded.load();
            reloaded.beginTickExplicit(sigData, List.of(v1, v2), v -> ((LargeTickTestVehicle) v).prog);
            final double dist2Reloaded = reloaded.scout(v2, v2.prog, 15.0, 100.0, true, false);
            check(dist2Reloaded >= 0.0, "Restored chain reservation from disk still blocks second train immediately after reload");
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }

    private static final class LargeTickTestVehicle extends Vehicle implements com.egehew.emtra.duck.ISignalVehicle {
        final double prog;
        final double spd;

        LargeTickTestVehicle(long id, Siding siding, Data data, ObjectArrayList<PathData> path, double prog, double spd) {
            super(extraFor(path), siding, TransportMode.TRAIN, data);
            try {
                Field idField = org.mtr.core.generated.data.NameColorDataBaseSchema.class.getDeclaredField("id");
                idField.setAccessible(true);
                idField.setLong(this, id);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
            this.prog = prog;
            this.spd = spd;
        }

        private static VehicleExtraData extraFor(ObjectArrayList<PathData> path) {
            JsonObject json = new JsonObject();
            JsonArray arr = new JsonArray();
            for (PathData pd : path) {
                JsonObject pdJson = new JsonObject();
                pd.serializeData(new JsonWriter(pdJson));
                arr.add(pdJson);
            }
            json.add("path", arr);
            json.addProperty("acceleration", 0.000002);
            json.addProperty("deceleration", 0.000002);
            return new VehicleExtraData(new JsonReader(json));
        }

        @Override public boolean getIsOnRoute() { return true; }
        @Override public double emtra$sigGetRailProgress() { return prog; }
        @Override public double emtra$sigGetSpeed() { return spd; }
        @Override public TransportMode emtra$sigGetTransportMode() { return TransportMode.TRAIN; }
        @Override public boolean emtra$sigIsCurrentlyManual() { return false; }
        @Override public double emtra$sigGetPathStoppingPoint() { return 100.0; }
        @Override public void emtra$sigClearStoppingCooldown() {}
    }

    private static void check(boolean ok, String description) {
        checks++;
        if (!ok) throw new AssertionError(description);
    }

    private static final class TestVehicle extends Vehicle implements IVehicle {
        private final int departure;
        TestVehicle(int departure, PathData path) {
            super(extra(path), SIDING, TransportMode.TRAIN, DATA);
            this.departure = departure;
        }
        private static VehicleExtraData extra(PathData path) {
            JsonObject json = new JsonObject(), pd = new JsonObject();
            path.serializeData(new JsonWriter(pd));
            JsonArray paths = new JsonArray(); paths.add(pd); json.add("path", paths);
            return new VehicleExtraData(new JsonReader(json));
        }
        @Override public boolean getIsOnRoute() { return true; }
        @Override public long getDepartureIndex() { return departure; }
        @Override public double emtra$getRailProgress() { return 0; }
        @Override public double emtra$getSpeed() { return 0; }
        @Override public long emtra$getElapsedDwellTime() { return 0; }
        @Override public long emtra$getUpcomingPlatformId() { return 0; }
        @Override public double emtra$getDistanceToUpcomingPlatform() { return 0; }
    }
}
