# Sourced by the checkout and packaged launchers.
sylph_voice_defaults() {
    local voice_dir="$1"
    if [[ -f "$voice_dir/whisper-cli" && -x "$voice_dir/whisper-cli" ]]; then
        if [[ "${SYLPH_STT_EXECUTABLE:-}" != /* || ! -f "${SYLPH_STT_EXECUTABLE:-}"
                || ! -x "${SYLPH_STT_EXECUTABLE:-}" ]]; then
            export SYLPH_STT_EXECUTABLE="$voice_dir/whisper-cli"
        fi
    fi
    if [[ -f "$voice_dir/ggml-tiny.en-q5_1.bin" && -r "$voice_dir/ggml-tiny.en-q5_1.bin" ]]; then
        if [[ "${SYLPH_STT_MODEL:-}" != /* || ! -f "${SYLPH_STT_MODEL:-}" || ! -r "${SYLPH_STT_MODEL:-}" ]]; then
            export SYLPH_STT_MODEL="$voice_dir/ggml-tiny.en-q5_1.bin"
        fi
    fi
    if [[ -f "$voice_dir/espeak-ng" && -x "$voice_dir/espeak-ng" ]]; then
        if [[ "${SYLPH_TTS_EXECUTABLE:-}" != /* || ! -f "${SYLPH_TTS_EXECUTABLE:-}"
                || ! -x "${SYLPH_TTS_EXECUTABLE:-}" ]]; then
            export SYLPH_TTS_EXECUTABLE="$voice_dir/espeak-ng"
        fi
    fi
}
