#!/usr/bin/env python3
"""Build a Forge 1.20.1 test jar from cached dependencies without Gradle sockets.

All mixins use remap=false. Refuse to package if direct Minecraft member calls
are introduced, since those would require the normal ForgeGradle reobfuscation.
"""
import argparse
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
from zipfile import ZipFile, ZIP_DEFLATED

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--jdk', type=Path, required=True, help='Java 17 JDK directory')
parser.add_argument('--mod-version', default='1.0.4-test1')
args = parser.parse_args()
root = Path(__file__).resolve().parents[1]
cache = Path.home() / '.gradle/caches'
modules = cache / 'modules-2/files-2.1'
mc = '1.20.1'
forge = '47.3.0'
mtr = '4.0.5'
version = f'{args.mod_version}+{mc}'


prism_libraries = Path.home() / '.var/app/org.prismlauncher.PrismLauncher/data/PrismLauncher/libraries'


def cached(group, artifact, number, any_version=False):
    paths = sorted((modules / group / artifact / number).glob('*/*.jar'))
    if not paths and any_version:
        # Compile-only API jars: Gradle may prune its cache, so accept any cached or Prism launcher version.
        paths = sorted((modules / group / artifact).glob('*/*/*.jar')) + sorted((prism_libraries / group.replace('.', '/') / artifact).glob('*/*.jar'))
    paths = [p for p in paths if not p.name.endswith(('-sources.jar', '-javadoc.jar')) and '-natives-' not in p.name]
    if not paths:
        raise SystemExit(f'Missing cached dependency: {group}:{artifact}:{number}')
    return paths[0]


classpath = [
    cache / f'forge_gradle/deobf_dependencies/maven/modrinth/minecraft-transit-railway/FORGE-{mtr}+{mc}_mapped_official_{mc}/minecraft-transit-railway-FORGE-{mtr}+{mc}_mapped_official_{mc}.jar',
    cache / f'forge_gradle/minecraft_user_repo/net/minecraftforge/forge/{mc}-{forge}_mapped_official_{mc}/forge-{mc}-{forge}_mapped_official_{mc}.jar',
    cached('net.minecraftforge', 'javafmllanguage', f'{mc}-{forge}'),
    cached('net.minecraftforge', 'fmlcore', f'{mc}-{forge}'),
    cached('net.minecraftforge', 'mergetool', '1.1.7'),
    cached('org.spongepowered', 'mixin', '0.8.5'),
    cached('com.google.code.findbugs', 'jsr305', '3.0.2'),
    cached('org.apache.logging.log4j', 'log4j-api', '2.20.0', any_version=True),
    cached('org.ow2.asm', 'asm', '9.7.1'),
    cached('org.ow2.asm', 'asm-tree', '9.7.1'),
    cached('it.unimi.dsi', 'fastutil', '8.5.9'),
    cached('org.lwjgl', 'lwjgl', '3.3.1'),
    cached('org.lwjgl', 'lwjgl-opengl', '3.3.1'),
    cached('org.lwjgl', 'lwjgl-openal', '3.3.1', any_version=True),
    cached('net.minecraftforge', 'fmlloader', f'{mc}-{forge}'),
    cached('org.joml', 'joml', '1.10.5'),
    cached('com.mojang', 'brigadier', '1.1.8', any_version=True),
    cached('com.mojang', 'authlib', '4.0.43', any_version=True),
]
for path in classpath:
    if not path.is_file():
        raise SystemExit(f'Missing cached dependency: {path}')

sources = sorted((root / 'src/main/java').rglob('*.java')) + sorted((root / 'forge/src/main/java').rglob('*.java'))
for path in [*(root / 'src/main/java/com/egehew/emtra/mixin').glob('*.java'),
             *(root / 'src/main/java/com/egehew/emtra/render/mixin').glob('*.java')]:
    if 'remap = false' not in path.read_text():
        raise SystemExit(f'Normal Gradle build required: {path.name} may need a refmap')

output = root / f'build/release/EMTRA-forge-{version}.jar'
output.parent.mkdir(parents=True, exist_ok=True)
with tempfile.TemporaryDirectory(prefix='emtra-forge-') as temporary:
    classes = Path(temporary) / 'classes'
    classes.mkdir()
    subprocess.run([str(args.jdk / 'bin/javac'), '-proc:none', '-encoding', 'UTF-8', '--release', '17',
                    '-cp', ':'.join(map(str, classpath)), '-d', str(classes), *map(str, sources)], check=True)
    names = ['.'.join(path.relative_to(classes).with_suffix('').parts) for path in classes.rglob('*.class')]
    # javac can reference an inherited Minecraft field through the MTR subclass.
    # Its owner then looks safe, but the unremapped field name fails on Forge.
    unsafe = re.compile(r'// (?:(?:InterfaceMethod|Method|Field) net/minecraft/|'
                        r'Field org/mtr/mapping/[^ ]+\.(?:visible|active|width|height):)')
    for start in range(0, len(names), 64):
        bytecode = subprocess.check_output([str(args.jdk / 'bin/javap'), '-c', '-p', '-classpath', str(classes),
                                            *names[start:start+64]], text=True)
        if match := unsafe.search(bytecode):
            raise SystemExit(f'Normal ForgeGradle reobfuscation required: {match.group()}')

    staging = Path(temporary) / output.name
    with ZipFile(staging, 'w', ZIP_DEFLATED) as jar:
        jar.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\r\nMixinConfigs: emtra.mixins.json,emtra.render.mixins.json,emtra.forge.mixins.json\r\n\r\n')
        jar.writestr('emtra.refmap.json', '{"mappings": {}, "data": {}}\n')
        for directory in [root / 'src/main/resources', root / 'forge/src/main/resources', classes]:
            for path in sorted(directory.rglob('*')):
                if not path.is_file():
                    continue
                name = path.relative_to(directory).as_posix()
                content = path.read_bytes()
                if name == 'META-INF/mods.toml':
                    content = content.decode().replace('${version}', version).replace('${minecraft_version}', mc).encode()
                jar.writestr(name, content)
    shutil.copy2(staging, output)
print(f'Built {output} ({output.stat().st_size} bytes)')
