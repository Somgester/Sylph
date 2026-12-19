#!/usr/bin/env bash
set -euo pipefail

bundle="$1"
build_dir="$2"
release=20261215
version=3.13.18
archive="cpython-$version%2B$release-x86_64-unknown-linux-gnu-install_only_stripped.tar.gz"
mkdir -p -- "$build_dir" "$bundle"

fetch_checked() {
    curl --fail --location --silent --show-error --retry 2 --connect-timeout 15 --max-time 120 \
        --proto '=https' --proto-redir '=https' -o "$2" "$1"
    printf '%s  %s\n' "$3" "$2" | sha256sum --check
}

printf 'Bundling Python %s for Work Mode...\n' "$version"
fetch_checked "https://github.com/astral-sh/python-build-standalone/releases/download/$release/$archive" \
    "$build_dir/python.tar.gz" ff74eb4cbfedf13968cb04545b4626bbcd1c05bf976f7dbaa625cb5143ef44b7
fetch_checked "https://codeload.github.com/astral-sh/python-build-standalone/tar.gz/refs/tags/$release" \
    "$build_dir/python-source.tar.gz" 05b0f102c23732e11ebeab2a65e5e16c378cd786eaf59c4337772ec15f023fb0

tar -xzf "$build_dir/python.tar.gz" -C "$bundle" --no-same-owner --no-same-permissions
# The install-only archive excludes the upstream build and native dependency notices.
mkdir -p -- "$bundle/python/licenses"
source_prefix="python-build-standalone-$release"
tar -xzf "$build_dir/python-source.tar.gz" -C "$bundle/python/licenses" --strip-components=1 \
    --no-same-owner --no-same-permissions --wildcards --no-wildcards-match-slash \
    "$source_prefix/LICENSE" "$source_prefix/LICENSE.*.txt"
