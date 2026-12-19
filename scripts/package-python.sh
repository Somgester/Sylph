#!/usr/bin/env bash
set -euo pipefail

bundle="$1"
build_dir="$2"
project="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
if ! command -v proto >/dev/null 2>&1; then
    echo "Install Proto and make it available on PATH to package the Work Mode runtime." >&2
    exit 1
fi
mkdir -p -- "$build_dir" "$bundle"
build_dir="$(cd -- "$build_dir" && pwd)"

echo "Bundling the locked Python runtime for Work Mode..."
python_executable="$(
    cd -- "$project/config/release-python" || exit 1
    export PROTO_HOME="$build_dir/proto"
    proto install python --config-mode local --reporter text --no-build --immutable-lockfile >&2 || exit 1
    proto bin python --config-mode local --reporter text
)"
python_root="$(cd -- "$(dirname -- "$python_executable")/.." && pwd)"
mkdir -p -- "$bundle/python"
cp -a -- "$python_root/." "$bundle/python/"

# The install-only archive excludes the upstream build and native dependency notices.
# Match this source release to the runtime artifact in the Proto lockfile.
release=20261026
licenses="$build_dir/python-source.tar.gz"
curl --fail --location --silent --show-error --retry 2 --connect-timeout 15 --max-time 120 \
    --proto '=https' --proto-redir '=https' -o "$licenses" \
    "https://codeload.github.com/astral-sh/python-build-standalone/tar.gz/refs/tags/$release"
printf '%s  %s\n' 68de4af184e78f6338a91ddb48570da92cbdc24138ff44527d58a1e23a4e86e9 "$licenses" | sha256sum --check
mkdir -p -- "$bundle/python/licenses"
source_prefix="python-build-standalone-$release"
tar -xzf "$licenses" -C "$bundle/python/licenses" --strip-components=1 \
    --no-same-owner --no-same-permissions --wildcards --no-wildcards-match-slash \
    "$source_prefix/LICENSE" "$source_prefix/LICENSE.*.txt"
