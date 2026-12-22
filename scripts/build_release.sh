#!/usr/bin/env bash
set +x
set -euo pipefail
umask 077
cd "$(git -C "$(dirname "$0")" rev-parse --show-toplevel)"
out=$(realpath -m "${1:-$HOME/tero-private}")
case "$out/" in "$PWD/"*) echo 'Usa una carpeta de salida fuera del repositorio.' >&2; exit 1;; esac
work=$(mktemp -d "$HOME/.tero-build.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
# Construir solo los archivos registrados, sin intermediarios en el repositorio.
key=$(python3 -c "import json;print(json.load(open('/home/ubuntu/.config/abacusai_auth_secrets.json'))['nvidia']['secrets']['api_key']['value'])")
export TERO_EMBED_NVIDIA_KEY="$key"
unset key
git archive HEAD | tar -x -C "$work"
cd "$work"
python3 - <<'PY'
import json, os, pathlib, subprocess, sys
home = pathlib.Path.home()
env = os.environ.copy()
env.setdefault('ANDROID_HOME', str(home / 'sdk'))
try:
    key = env['TERO_EMBED_NVIDIA_KEY']
    if len(key) != 70 or not key.startswith('nvapi-') or any(
        word in key.lower() for word in ('redacted', 'intentionally', 'placeholder')
    ):
        sys.exit('Formato de clave no válido; se cancela la compilación.')
    env.setdefault('TERO_STORE_FILE', str(home / 'sign/test.jks'))
    env.setdefault('TERO_KEY_ALIAS', 'prueba')
    if not env.get('TERO_STORE_PASSWORD'):
        env['TERO_STORE_PASSWORD'] = (home / 'sign/pass').read_text().strip()
    env.setdefault('TERO_KEY_PASSWORD', env['TERO_STORE_PASSWORD'])
except (KeyError, ValueError, AttributeError, OSError, TypeError):
    sys.exit('No se pudo cargar la clave o la configuración de firma.')
cmd = ['./gradlew','--no-daemon','--no-build-cache','--no-configuration-cache','--max-workers=3',
       '-Pkotlin.compiler.execution.strategy=in-process','testDebugUnitTest','assembleDebug','assembleRelease']
with subprocess.Popen(cmd, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT) as build:
    for line in build.stdout:
        for name in ('TERO_EMBED_NVIDIA_KEY','TERO_STORE_PASSWORD','TERO_KEY_PASSWORD'):
            line = line.replace(env[name].encode(), b'[oculto]')
        sys.stdout.buffer.write(line)
        sys.stdout.buffer.flush()
    if build.wait():
        sys.exit('Gradle no completó la compilación.')

import re, zipfile
for variant in ('debug', 'release'):
    with zipfile.ZipFile(f'app/build/outputs/apk/{variant}/app-{variant}.apk') as z:
        dex = z.read('classes.dex')
    count = len(re.findall(b'nvapi-', dex))
    bad = b'REDACTED' in dex or b'intentionally' in dex
    print(f'{variant}: nvapi en dex: {count}, placeholder: {bad}')
    if not count or bad or key.encode() not in dex:
        sys.exit('Error de empaquetado de Gradle: DEX principal no válido.')
PY
unset TERO_EMBED_NVIDIA_KEY
mkdir -p "$out"
for variant in debug release; do
    install -m 600 "app/build/outputs/apk/$variant/app-$variant.apk" "$out/app-$variant.apk"
done
mkdir -p "$out/tests"
cp app/build/test-results/testDebugUnitTest/TEST-*.xml "$out/tests/"
