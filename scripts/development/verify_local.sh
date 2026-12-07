#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/../.."

if [ -z "${ANDROID_HOME:-}" ]; then
    for candidate in "${ANDROID_SDK_ROOT:-}" "$HOME/Android/Sdk" "/usr/lib/android-sdk"; do
        if [ -n "$candidate" ] && [ -d "$candidate" ]; then
            export ANDROID_HOME="$candidate"
            break
        fi
    done
fi

echo "=== Running Source Hygiene & Secret/Path Leak Checks ==="
python3 - <<'PY'
import pathlib, re

bad_em_dash = []
bad_nul = []
bad_placeholder = []
bad_leaks = []
placeholder_re = re.compile(r'Phase [0-9]|TODO|FIXME')
leak_re = re.compile('|'.join([
    '/' + 'root/',
    '/' + 'home/',
    '/' + 'Users/',
    'BEGIN ' + '.*PRIVATE ' + 'KEY',
    'ghp' + '_[A-Za-z0-9]{10,}',
    'github' + '_pat_',
    'AIza' + '[0-9A-Za-z_-]{20,}',
]))

for p in pathlib.Path('.').rglob('*'):
    if not p.is_file():
        continue
    if any(part in {'.git', '.gradle', '.kotlin', 'build', 'release_artifacts'} for part in p.parts):
        continue
    raw = p.read_bytes()
    is_source = p.parts[:2] == ('app', 'src')
    if is_source and b'\x00' in raw:
        bad_nul.append(str(p))
    try:
        text = raw.decode('utf-8')
    except UnicodeDecodeError:
        continue
    if '\u2014' in text:
        bad_em_dash.append(str(p))
    if is_source and placeholder_re.search(text):
        bad_placeholder.append(str(p))
    if leak_re.search(text):
        bad_leaks.append(str(p))

print(f"Hygiene: em_dash={len(bad_em_dash)} nul={len(bad_nul)} src_placeholders={len(bad_placeholder)} leaks={len(bad_leaks)}")
if bad_em_dash or bad_nul or bad_placeholder or bad_leaks:
    print("em_dash:", bad_em_dash)
    print("nul:", bad_nul)
    print("placeholders:", bad_placeholder)
    print("leaks:", bad_leaks)
    raise SystemExit(1)
PY

echo "=== Running Unit Tests ==="
./gradlew testDebugUnitTest --no-daemon

echo "=== Running Android Lint ==="
./gradlew lintDebug --no-daemon

echo "=== Building Debug APK, Release APK, and Release AAB ==="
./gradlew assembleDebug assembleRelease bundleRelease --no-daemon

echo "=== Artifact Sizes ==="
ls -lh app/build/outputs/apk/debug/*.apk app/build/outputs/apk/release/*.apk app/build/outputs/bundle/release/*.aab
