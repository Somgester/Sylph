#!/usr/bin/env bash
set -euo pipefail

if [[ "$(uname -s)/$(uname -m)" != Linux/x86_64 ]]; then
    echo "Build the Linux x86-64 bundle on a Linux x86-64 host." >&2
    exit 1
fi

project="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
source "$project/init.sh"
cd "$project"
./gradlew :app:installDist

stage="$(mktemp -d)"
trap 'rm -rf -- "$stage"' EXIT
cp -a app/build/install/app "$stage/sylph"
mkdir -p "$stage/sylph/javafx"
mv -- "$stage/sylph/lib"/javafx-*.jar "$stage/sylph/javafx/"
herdr_dir="$stage/sylph/lib/herdr"
"$project/scripts/setup-herdr.sh" --bundle-dir "$herdr_dir/bin"
herdr_version="$("$herdr_dir/bin/herdr" --version)"
herdr_version="${herdr_version#herdr }"
curl --fail --location --silent --show-error --retry 2 --connect-timeout 15 --max-time 60 \
    "https://raw.githubusercontent.com/herdrdev/herdr/v$herdr_version/LICENSE" -o "$herdr_dir/LICENSE"
cp -- scripts/setup-herdr-agents.sh scripts/setup-kiro-capture.sh "$herdr_dir/"
cp -- scripts/install-desktop.sh app/src/main/resources/icons/sylph.path "$stage/sylph/"
bash scripts/package-python.sh "$stage/sylph" "$stage/python-build"
bash scripts/package-voice.sh "$stage/sylph/voice" "$stage/voice-build"
cp -- scripts/voice-env.sh "$stage/sylph/voice/"
"$JAVA_HOME/bin/jlink" --add-modules java.se,jdk.unsupported,jdk.crypto.ec,jdk.httpserver,jdk.jsobject,jdk.xml.dom,jdk.zipfs,jdk.charsets,jdk.localedata \
    --strip-debug --no-header-files --no-man-pages --compress=2 --output "$stage/sylph/runtime"

cat > "$stage/sylph/bin/sylph" <<'LAUNCHER'
#!/usr/bin/env bash
set -euo pipefail
launcher="$(readlink -f -- "${BASH_SOURCE[0]}")"
bundle="$(cd -- "$(dirname -- "$launcher")/.." && pwd)"
if [[ "${1:-}" == --work-mode-server ]]; then
    shift
    exec "$bundle/python/bin/python3" -E -S -B "$bundle/lib/work-mode/work-mode-server.py" "$@"
fi
export PATH="$bundle/lib/herdr/bin:$PATH"
source "$bundle/voice/voice-env.sh"
sylph_voice_defaults "$bundle/voice"
exec "$bundle/runtime/bin/java" \
    "-Dsylph.workMode.launcher=$launcher" \
    --module-path "$bundle/javafx" --add-modules javafx.controls,javafx.web \
    -cp "$bundle/lib/*" dev.somgester.sylph.App "$@"
LAUNCHER
chmod 755 "$stage/sylph/bin/sylph"
ln -sfn sylph "$stage/sylph/bin/app"

output="$project/app/build/releases"
mkdir -p -- "$output"
archive=sylph-linux-x86_64.tar.gz
tar -C "$stage" -czf "$output/$archive" sylph
(cd "$output" && sha256sum "$archive" > "$archive.sha256")
cp -- "$project/install.sh" "$output/install.sh"
printf 'Release files written to %s\n' "$output"
