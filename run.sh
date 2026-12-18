#!/usr/bin/env bash
set -euo pipefail

SYLPH_SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
cd "$SYLPH_SCRIPT_DIR"
source "$SYLPH_SCRIPT_DIR/init.sh"

if [[ "$OSTYPE" == linux* ]]; then
    sylph_data_dir="${XDG_DATA_HOME:-$HOME/.local/share}"
    [[ "$sylph_data_dir" == /* ]] || sylph_data_dir="$HOME/.local/share"
    sylph_voice_dir="$sylph_data_dir/sylph/current/voice"
    if [[ -x "$sylph_voice_dir/whisper-cli" && -r "$sylph_voice_dir/ggml-tiny.en-q5_1.bin" ]]; then
        export SYLPH_STT_EXECUTABLE="${SYLPH_STT_EXECUTABLE:-$sylph_voice_dir/whisper-cli}"
        export SYLPH_STT_MODEL="${SYLPH_STT_MODEL:-$sylph_voice_dir/ggml-tiny.en-q5_1.bin}"
    fi
    if [[ -x "$sylph_voice_dir/espeak-ng" ]]; then
        export SYLPH_TTS_EXECUTABLE="${SYLPH_TTS_EXECUTABLE:-$sylph_voice_dir/espeak-ng}"
    fi
fi

if [[ "$OSTYPE" == linux* && "${SYLPH_SKIP_DESKTOP_INSTALL:-0}" != 1 && -t 0 ]]; then
    printf 'Install Sylph as a desktop app for faster launching? [y/N] '
    if read -r answer; then
        case "$answer" in
            y|Y|yes|YES|Yes)
                if ! bash "$SYLPH_SCRIPT_DIR/scripts/install-desktop.sh"; then
                    printf 'Could not refresh Sylph desktop icon; continuing app launch.\n' >&2
                fi
                ;;
        esac
    else
        printf '\n'
    fi
fi

# The JavaFX run task captures source sets that Gradle cannot configuration-cache.
export SYLPH_UPDATE_ROOT="$SYLPH_SCRIPT_DIR"
export SYLPH_HERDR_WRAPPER_DIR="$SYLPH_SCRIPT_DIR/scripts/herdr-shell"
exec ./gradlew :app:run --no-configuration-cache "$@"
