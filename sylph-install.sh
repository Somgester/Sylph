#!/usr/bin/env bash
set -euo pipefail

usage() {
    echo "Usage: bash install.sh [--archive PATH] [--skip-agent-hooks]"
}

local_archive=""
setup_hooks=true
while [[ $# -gt 0 ]]; do
    case "$1" in
        --help)
            usage
            exit 0 ;;
        --archive)
            if [[ $# -lt 2 || -z "$2" || "$2" == --* || -n "$local_archive" ]]; then
                usage >&2
                exit 2
            fi
            local_archive="$2"
            shift ;;
        --skip-agent-hooks)
            setup_hooks=false ;;
        *)
            usage >&2
            exit 2 ;;
    esac
    shift
done
if [[ "$(uname -s)/$(uname -m)" != Linux/x86_64 ]]; then
    echo "This Sylph installer supports Linux x86-64." >&2
    exit 1
fi

data_dir="${XDG_DATA_HOME:-$HOME/.local/share}"
[[ "$data_dir" == /* ]] || data_dir="$HOME/.local/share"
install_dir="$data_dir/sylph"
bin_dir="$HOME/.local/bin"
launcher="$bin_dir/sylph"
managed_launcher="$install_dir/current/bin/sylph"
if [[ -e "$launcher" || -L "$launcher" ]]; then
    if [[ ! -L "$launcher" || "$(readlink -- "$launcher")" != "$managed_launcher" ]]; then
        printf 'An existing launcher already occupies %s\n' "$launcher" >&2
        exit 1
    fi
fi

mkdir -p -- "$install_dir" "$bin_dir"
stage="$(mktemp -d "$install_dir/.install.XXXXXXXX")"
trap 'rm -rf -- "$stage"' EXIT

asset=sylph-linux-x86_64.tar.gz
archive="$stage/$asset"
checksum="$archive.sha256"
if [[ -n "$local_archive" ]]; then
    cat -- "$local_archive" > "$archive"
    cat -- "$local_archive.sha256" > "$checksum"
else
    release=https://github.com/Somgester/Sylph/releases/latest/download
    curl -fsSL --proto '=https' --proto-redir '=https' -o "$archive" "$release/$asset"
    curl -fsSL --proto '=https' --proto-redir '=https' -o "$checksum" "$release/$asset.sha256"
fi

read -r expected _ < "$checksum"
if [[ ! "$expected" =~ ^[a-fA-F0-9]{64}$ ]] ||
    ! (cd "$stage" && printf '%s  %s\n' "$expected" "$asset" | sha256sum --check --status); then
    echo "Sylph archive checksum validation failed." >&2
    exit 1
fi

tar -xzf "$archive" -C "$stage" --no-same-owner --no-same-permissions
bundle="$stage/sylph"
if [[ ! -x "$bundle/bin/sylph" || ! -x "$bundle/runtime/bin/java" || ! -f "$bundle/lib/app.jar"
    || ! -x "$bundle/lib/herdr/bin/herdr" || ! -x "$bundle/lib/herdr/setup-herdr-agents.sh"
    || ! -x "$bundle/lib/herdr/setup-kiro-capture.sh" ]]; then
    echo "Sylph archive is missing the application, bundled Java, or Herdr components." >&2
    exit 1
fi

version_dir="$install_dir/bundle-${expected,,}"
if [[ ! -d "$version_dir" ]]; then
    mv -nT -- "$bundle" "$version_dir"
fi
ln -s -- "$version_dir" "$stage/current"
mv -fT -- "$stage/current" "$install_dir/current"
if [[ ! -L "$launcher" ]]; then
    ln -s -- "$managed_launcher" "$launcher"
fi

if "$setup_hooks"; then
    herdr_dir="$version_dir/lib/herdr"
    if ! PATH="$herdr_dir/bin:$PATH" "$herdr_dir/setup-herdr-agents.sh"; then
        echo "Some Codex or Claude Code hooks need additional setup." >&2
    fi
    if ! "$herdr_dir/setup-kiro-capture.sh"; then
        echo "The Kiro session hook needs additional setup." >&2
    fi
fi

printf 'Sylph installed. Launch it with %s\n' "$launcher"
case ":$PATH:" in
    *":$bin_dir:"*) ;;
    *) printf 'Add %s to PATH to launch with just sylph.\n' "$bin_dir" ;;
esac
