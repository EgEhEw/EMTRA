# Building and Testing

## Prerequisites

- **JDK 17** (for example GraalVM JDK 17 or Eclipse Temurin 17)
- Network access on the first build to populate Gradle's dependency cache (subsequent builds can run offline)

## Building All Variants

Use the helper script to compile all four loader/version targets into `build/release/`:

```bash
./build_all.sh
```

Or build individual targets directly with Gradle:

```bash
# Fabric 1.20.1
./gradlew :fabric:build -Pminecraft_version=1.20.1

# Fabric 1.20.4
./gradlew :fabric:build -Pminecraft_version=1.20.4

# Forge 1.20.1
./gradlew :forge:build -Pminecraft_version=1.20.1

# Forge 1.20.4
./gradlew :forge:build -Pminecraft_version=1.20.4
```

## Headless Regression Suite

EMTRA includes a headless Java regression suite that runs against cached dependencies without launching Gradle or Minecraft:

```bash
# Core regression suite (400+ checks: routing, PIDS, signals, passenger displays, presets)
python3 tests/run_checks.py

# Include bytecode compatibility checks against real MAGIC and FangSu JARs
python3 tests/run_checks.py \
  --magic-jar /path/to/MAGIC-1.6.0-1.20.1.jar \
  --fangsu-jar /path/to/fangsu-mc1.20.1-FORGE.jar
```

Run `python3 tests/run_checks.py --help` to see additional flags for OBJ/ABB vehicle packs, JCM Rhino integration, and poster packs.

## Offline Forge Test Builder

If Gradle cannot open local daemon sockets in a restricted environment, a standalone script packages a Forge 1.20.1 test JAR from cached dependencies:

```bash
python3 tools/build_offline_forge.py --jdk /path/to/java17 --mod-version 1.5.0-test1
```

Release artifacts should always be built through Gradle (or GitHub Actions).
