#!/usr/bin/env bash
set -euo pipefail

if ! command -v herdr >/dev/null 2>&1; then
    for candidate in "$HOME/.local/share/sylph/tools/bin/herdr" "$HOME/.local/bin/herdr"; do
        if [[ -x "$candidate" ]]; then
            export PATH="${candidate%/*}:$PATH"
            break
        fi
    done
fi

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
failed=0
for agent in codex claude; do
    command -v "$agent" >/dev/null 2>&1 || continue
    if ! command -v python3 >/dev/null 2>&1; then
        echo "Herdr session restore for $agent needs Python 3." >&2
        failed=1
        continue
    fi
    if [[ "$agent" == codex ]]; then
        config_dir="${CODEX_HOME:-$HOME/.codex}"
        config_files=(hooks.json config.toml)
    else
        config_dir="${CLAUDE_CONFIG_DIR:-$HOME/.claude}"
        config_files=(settings.json)
    fi
    if [[ ! -d "$config_dir" ]]; then
        echo "Launch $agent once to create its configuration, then rerun $0." >&2
        failed=1
        continue
    fi
    for config_file in "${config_files[@]}"; do
        if [[ -L "$config_dir/$config_file" ]]; then
            echo "Skipping $agent hook setup because $config_dir/$config_file is a symbolic link." >&2
            failed=1
            continue 2
        fi
    done
    if ! herdr integration install "$agent" ||
        ! python3 "$script_dir/kiro-session-hook.py" --install-agent "$agent" "$config_dir" \
            "${SYLPH_KIRO_HELPER_DIR:-$HOME/.sylph/kiro-hooks}"; then
        failed=1
    fi
done
exit "$failed"
