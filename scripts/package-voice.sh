#!/usr/bin/env bash
set -euo pipefail

voice_dir="$1"
build_dir="$2"
mkdir -p -- "$voice_dir/share" "$voice_dir/licenses" "$build_dir"

fetch() {
    local options=(--fail --location --silent --show-error --retry 2 --connect-timeout 15 --max-time 120)
    curl "${options[@]}" --proto '=https' --proto-redir '=https' -o "$2" "$1"
}

fetch_checked() {
    fetch "$1" "$2"
    printf '%s  %s\n' "$3" "$2" | sha256sum --check
}

echo "Building bundled Whisper CLI..."
fetch_checked "https://codeload.github.com/ggml-org/whisper.cpp/tar.gz/refs/tags/v1.8.6" "$build_dir/whisper.tar.gz" \
    f8e632016ceae556f3132a16c7f704be1e7715595041f474fa81a2b64c1abf7c
tar -xzf "$build_dir/whisper.tar.gz" -C "$build_dir"
whisper="$build_dir/whisper.cpp-1.8.6"
cmake -G Ninja -S "$whisper" -B "$build_dir/whisper-build" -DCMAKE_BUILD_TYPE=Release \
    -DBUILD_SHARED_LIBS=OFF -DWHISPER_BUILD_TESTS=OFF -DWHISPER_BUILD_SERVER=OFF \
    -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_SSE42=OFF -DGGML_AVX=OFF -DGGML_AVX2=OFF \
    -DGGML_BMI2=OFF -DGGML_FMA=OFF -DGGML_F16C=OFF
cmake --build "$build_dir/whisper-build" --target whisper-cli --parallel 4
install -m 755 "$build_dir/whisper-build/bin/whisper-cli" "$voice_dir/whisper-cli"
cp -- "$whisper/LICENSE" "$voice_dir/licenses/whisper.cpp-MIT"
model_revision=fb5ed9369c26eaf08392504d8446da431e0fffb9
model=ggml-tiny.en-q5_1.bin
fetch_checked "https://huggingface.co/ggerganov/whisper.cpp/resolve/$model_revision/$model?download=true" \
    "$voice_dir/$model" c77c5766f1cef09b6b7d47f21b546cbddd4157886b3b5d6d4f709e91e66c7c2b
fetch "https://raw.githubusercontent.com/openai/whisper/v20250625/LICENSE" "$voice_dir/licenses/whisper-model-MIT"

echo "Building bundled eSpeak NG..."
espeak_archive="$voice_dir/licenses/espeak-ng-1.52.0-source.tar.gz"
fetch_checked "https://codeload.github.com/espeak-ng/espeak-ng/tar.gz/refs/tags/1.52.0" "$espeak_archive" \
    bb4338102ff3b49a81423da8a1a158b420124b055b60fa76cfb4b18677130a23
tar -xzf "$espeak_archive" -C "$build_dir"
espeak="$build_dir/espeak-ng-1.52.0"
cmake -G Ninja -S "$espeak" -B "$build_dir/espeak-build" -DCMAKE_BUILD_TYPE=Release \
    -DBUILD_SHARED_LIBS=OFF -DUSE_LIBPCAUDIO=OFF -DUSE_LIBSONIC=OFF -DUSE_MBROLA=OFF
cmake --build "$build_dir/espeak-build" --parallel 4
install -m 755 "$build_dir/espeak-build/src/espeak-ng" "$voice_dir/espeak-ng.bin"
cp -a -- "$build_dir/espeak-build/espeak-ng-data" "$voice_dir/share/"
cp -- "$espeak"/COPYING* "$voice_dir/licenses/"
cp -- "${BASH_SOURCE[0]}" "$voice_dir/licenses/package-voice.sh"
cat > "$voice_dir/espeak-ng" <<'LAUNCHER'
#!/usr/bin/env bash
set -euo pipefail
directory="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
export ESPEAK_DATA_PATH="$directory/share"
exec "$directory/espeak-ng.bin" "$@"
LAUNCHER
chmod 755 "$voice_dir/espeak-ng"
