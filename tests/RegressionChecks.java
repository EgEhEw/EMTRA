import com.egehew.emtra.compat.AlternatePlatformConfig;
import com.egehew.emtra.compat.AlternatePlatformConfig.Provider;
import com.egehew.emtra.compat.EmtraMixinPlugin;
import com.egehew.emtra.compat.MagicMtrCompat;
import com.egehew.emtra.data.ArrivalRouting;
import com.egehew.emtra.data.RoutingPathData;
import com.egehew.emtra.duck.IVehicle;
import com.egehew.emtra.render.PidsTextPatch;
import org.mtr.core.data.*;
import org.mtr.core.serializer.JsonReader;
import org.mtr.core.serializer.JsonWriter;
import org.mtr.core.tool.Angle;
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
        check(!MagicMtrCompat.isPresent(), "Magic must remain optional");
        testArrivals();
        testRouting();
        testProviderConfig();
        testMixinTargets();
        testPidsTextBatch();
        if (args.length > 0) testMagicBytecode(Path.of(args[0]));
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
    }

    private static void testPidsTextBatch() throws Exception {
        final String descriptor = "(Ljava/lang/String;IIIZI)V";
        final ClassNode holder = new ClassNode();
        try (var stream = RegressionChecks.class.getResourceAsStream("/org/mtr/mapping/mapper/GraphicsHolder.class")) {
            new ClassReader(Objects.requireNonNull(stream)).accept(holder, 0);
        }
        final MethodNode original = holder.methods.stream()
                .filter(method -> method.name.equals("drawText") && method.desc.equals(descriptor)).findFirst().orElseThrow();
        final int originalSize = original.instructions.size();
        final MethodNode bridge = new MethodNode(Opcodes.ACC_PUBLIC, "emtra$drawPidsText", descriptor, null, null);
        holder.methods.add(bridge);
        check(PidsTextPatch.apply(holder), "Recognize MTR's String drawText method");
        new Analyzer<>(new BasicVerifier()).analyze(holder.name, bridge);
        check(original.instructions.size() == originalSize, "Keep MTR's original text entry point intact");
        int bufferReads = 0, fontCalls = 0, fallbacks = 0, otherVoidCalls = 0;
        for (AbstractInsnNode insn : bridge.instructions) {
            if (insn instanceof FieldInsnNode field && field.name.equals("vertexConsumerProvider")) bufferReads++;
            if (insn instanceof MethodInsnNode call) {
                if (call.desc.startsWith("(Ljava/lang/String;FFIZLorg/joml/Matrix4f;")) fontCalls++;
                if (call.owner.equals(holder.name) && call.name.equals("drawText")) fallbacks++;
                else if (call.desc.endsWith(")V")) otherVoidCalls++;
            }
        }
        check(bufferReads == 2 && fontCalls == 1, "Use the world buffer and MTR's original font call");
        check(fallbacks == 1 && otherVoidCalls == 0, "World text leaves flushing to the engine and GUI text keeps its original path");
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
