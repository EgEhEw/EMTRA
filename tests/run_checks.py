#!/usr/bin/env python3
"""Run headless regressions with cached dependencies; no Gradle/network required."""
import argparse
from pathlib import Path
import subprocess
import tempfile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--mtr-jar', type=Path)
parser.add_argument('--libraries', type=Path, help='Optional launcher libraries directory for offline dependencies')
parser.add_argument('--magic-jar', type=Path, help='Optional MAGIC jar for compatibility bytecode checks')
parser.add_argument('--fangsu-jar', type=Path, help='Optional FangSu jar for the replacement door scan checks')
parser.add_argument('--obj-pack', type=Path, help='Optional MTR OBJ vehicle pack with EMTRA surfaces')
parser.add_argument('--abb-pack', type=Path, help='Optional ABB zip with version 1 surface manifest')
parser.add_argument('--jcm-jar', type=Path, help='Optional JCM PIDS and Rhino bridge integration tests')
parser.add_argument('--emtra-jar', type=Path, help='Compiled EMTRA jar to check PIDS redirects against --jcm-jar')
parser.add_argument('--poster-pack', type=Path, help='Optional EMTRA multimedia sample pack for GIF integration checks')
parser.add_argument('--preset', type=Path, help='Test a copy of an existing passenger preset')
parser.add_argument('--previews', type=Path, help='Optional folder for passenger display previews')
args = parser.parse_args()
root = Path(__file__).resolve().parents[1]
cache = Path.home() / '.gradle/caches/modules-2/files-2.1'


def cached(group, artifact, version):
    jars = sorted((cache / group / artifact / version).glob('*/*.jar'))
    jars = [p for p in jars if not p.name.endswith(('-sources.jar', '-javadoc.jar'))]
    if not jars and args.libraries:
        directory = args.libraries / group.replace('.', '/') / artifact
        for candidate in ([version, '9.9.1'] if group == 'org.ow2.asm' else [version]):
            jar = directory / candidate / f'{artifact}-{candidate}.jar'
            if jar.is_file():
                return jar.resolve()
    if not jars:
        raise SystemExit(f'Missing cached dependency: {group}:{artifact}:{version}')
    return jars[0]


mtr = args.mtr_jar or cached('maven.modrinth', 'minecraft-transit-railway', 'FABRIC-4.0.5+1.20.1')
jars = [mtr, cached('org.spongepowered', 'mixin', '0.8.5'),
        cached('com.google.code.findbugs', 'jsr305', '3.0.2'),
        cached('org.apache.logging.log4j', 'log4j-api', '2.19.0')]
jars += [cached('io.netty', artifact, '4.1.82.Final') for artifact in ['netty-buffer', 'netty-common']]
jars += [cached('org.ow2.asm', artifact, '9.7.1') for artifact in ['asm', 'asm-tree', 'asm-analysis']]
# These sources use MTR and Mixin without needing Minecraft's mapped client classes.
source_root = root / 'src/main/java/com/egehew/emtra'
excluded_mixins = {'DashboardScreenMixin.java', 'BlockSignalBaseMixin.java', 'BlockSignalBaseUseMixin.java', 'ItemBrushSignalMixin.java'}
sources = [p for package in ['compat', 'data', 'duck', 'mixin', 'signal'] for p in (source_root / package).glob('*.java')
           if p.name not in excluded_mixins]
sources += [source_root / 'passenger' / (name + '.java') for name in
            ('PassengerData', 'PassengerSettings', 'PassengerPresets', 'SurfaceLayout', 'PassengerDisplay', 'BootScreens', 'CabinPreview', 'MultimediaScript', 'TrustedScript', 'RouteDiagram', 'RoutePaper', 'MediaClip')]
sources += [root / 'tests/PassengerChecks.java', root / 'tests/PassengerPresetChecks.java', root / 'tests/AbbSurfaceChecks.java', root / 'tests/ObjCabinChecks.java']
sources += [source_root / 'EmtraMod.java', source_root / 'render/PidsTextPatch.java',
            source_root / 'render/JcmCulledSoundPatch.java', source_root / 'render/JcmPidsCache.java',
            source_root / 'render/RolledQuadCache.java', source_root / 'render/DoorLoopPatch.java', source_root / 'render/MetropolisDoorPatch.java',
            source_root / 'render/MixinOrigin.java', source_root / 'render/PassengerStopsPatch.java', source_root / 'render/PassengerStops.java', source_root / 'render/EmtraClientConfig.java',
            source_root / 'render/DoorScan.java', source_root / 'render/JcmClockFormat.java', source_root / 'render/RailQuadBuffer.java',
            source_root / 'render/SparseOcclusionCache.java', source_root / 'render/FastOcclusionMath.java',
            source_root / 'render/VehicleSeatMath.java', source_root / 'render/VehicleRiderMath.java',
            source_root / 'render/VehicleSeatPosePatch.java', source_root / 'render/RemotePlayerRidePatch.java',
            source_root / 'render/VehicleStopSmoothing.java']
if args.emtra_jar:
    if not args.jcm_jar:
        parser.error('--emtra-jar requires --jcm-jar')
    sources.append(root / 'tests/JcmTextChecks.java')
with tempfile.TemporaryDirectory(prefix='emtra-checks-') as directory:
    classpath = ':'.join(str(path.resolve()) for path in [root / 'src/main/resources', *jars])
    subprocess.run(['javac', '-proc:none', '--release', '17', '-cp', classpath, '-d', directory,
                    *map(str, sources), str(root / 'tests/RegressionChecks.java')], check=True)
    subprocess.run(['java', '-Djava.awt.headless=true', '-cp', directory + ':' + classpath, 'RegressionChecks',
                    str(args.magic_jar.resolve()) if args.magic_jar else '',
                    *([str(args.fangsu_jar.resolve())] if args.fangsu_jar else [])], cwd=directory, check=True)

    subprocess.run(['java', '-Djava.awt.headless=true', '-cp', directory + ':' + classpath, 'PassengerPresetChecks',
                    str(args.preset.resolve()) if args.preset else '', str(args.poster_pack.resolve()) if args.poster_pack else ''],
                   cwd=root, check=True)
    if args.emtra_jar:
        pids_classpath = ':'.join([directory, str(args.emtra_jar.resolve()), str(args.jcm_jar.resolve()), classpath])
        subprocess.run(['java', '-cp', pids_classpath, 'JcmTextChecks'], cwd=root, check=True)
    if args.abb_pack:
        subprocess.run(['java', '-Djava.awt.headless=true', '-cp', directory + ':' + classpath, 'AbbSurfaceChecks',
                        str(args.abb_pack.resolve()), *([str(args.previews.resolve())] if args.previews else [])], cwd=root, check=True)
    if args.obj_pack:
        subprocess.run(['java', '-Djava.awt.headless=true', '-cp', directory + ':' + classpath, 'com.egehew.emtra.passenger.ObjCabinChecks',
                        str(args.obj_pack.resolve()), *([str(args.previews.resolve())] if args.previews else [])], cwd=root, check=True)
    if args.previews:
        if args.jcm_jar:
            classpath += ':' + str(args.jcm_jar.resolve())
        args.previews.mkdir(exist_ok=True, parents=True)
        subprocess.run(['java', '-Djava.awt.headless=true', '-cp', directory + ':' + classpath,
                        'PassengerChecks', str(args.previews.resolve()),
                        *([str(args.poster_pack.resolve())] if args.poster_pack else [])], cwd=root, check=True)
