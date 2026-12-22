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
git archive HEAD | tar -x -C "$work"
cd "$work"
python3 - <<'PY'
import json, os, pathlib, subprocess, sys
home = pathlib.Path.home()
env = os.environ.copy()
env.setdefault('ANDROID_HOME', str(home / 'sdk'))
try:
    with (home / '.config/abacusai_auth_secrets.json').open() as f:
        key = json.load(f)['nvidia']['secrets']['api_key']['value'].strip()
    if not key:
        raise ValueError()
    env['TERO_EMBED_NVIDIA_KEY'] = key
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
    sys.exit(build.wait())
PY
mkdir -p "$out"
for variant in debug release; do
    install -m 600 "app/build/outputs/apk/$variant/app-$variant.apk" "$out/app-$variant.apk"
done
mkdir -p "$out/tests"
cp app/build/test-results/testDebugUnitTest/TEST-*.xml "$out/tests/"
