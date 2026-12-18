#!/usr/bin/env python3
"""Install release assets and launch Sylph under an isolated X display."""

import argparse
import configparser
import os
from pathlib import Path
import subprocess
import tempfile
import time


def verify_window(launcher, workspace, env):
    with tempfile.TemporaryFile() as log:
        with subprocess.Popen([launcher, "."], cwd=workspace, env=env, stdout=log, stderr=log) as app:
            try:
                deadline = time.monotonic() + 25
                while app.poll() is None and time.monotonic() < deadline:
                    windows = subprocess.check_output(["xwininfo", "-root", "-tree"], env=env,
                                                      encoding="utf-8", errors="replace", timeout=3)
                    if '"Sylph": ("dev.somgester.sylph.EditorApp"' in windows:
                        return
                    time.sleep(0.2)
                log.seek(0)
                raise RuntimeError(f"The installed launcher did not open a Sylph window.\n"
                                   f"{log.read().decode(errors='replace')}")
            finally:
                if app.poll() is None:
                    app.terminate()
                    try:
                        app.wait(timeout=5)
                    except subprocess.TimeoutExpired:
                        app.kill()


def smoke_install(releases):
    archive = releases / "sylph-linux-x86_64.tar.gz"
    with tempfile.TemporaryDirectory(prefix="sylph-release-smoke-") as temp:
        root = Path(temp)
        home = root / "home"
        data = root / "data"
        home.mkdir()
        env = dict(os.environ, HOME=str(home), XDG_DATA_HOME=str(data),
                   XDG_CONFIG_HOME=str(root / "config"), XDG_CACHE_HOME=str(root / "cache"),
                   XDG_STATE_HOME=str(root / "state"), GDK_BACKEND="x11",
                   JDK_JAVA_OPTIONS=f'-Duser.home="{home}"')
        env.pop("DBUS_SESSION_BUS_ADDRESS", None)
        subprocess.run(["bash", releases / "install.sh", "--archive", archive, "--skip-agent-hooks"],
                       env=env, check=True, timeout=90)

        current = data / "sylph/current"
        launcher = home / ".local/bin/sylph"
        if not current.is_symlink() or not launcher.is_symlink() or launcher.readlink() != current / "bin/sylph":
            raise RuntimeError("Installed launcher does not point to the active Sylph bundle.")
        desktop = data / "applications/dev.somgester.sylph.desktop"
        entry = configparser.ConfigParser(interpolation=None)
        with desktop.open(encoding="utf-8") as handle:
            entry.read_file(handle)
        icon = data / "icons/hicolor/scalable/apps/dev.somgester.sylph.svg"
        if entry["Desktop Entry"]["Exec"] != f'"{launcher}"' or entry["Desktop Entry"]["Icon"] != str(icon):
            raise RuntimeError("Desktop entry does not point to the installed launcher and icon.")
        if not icon.is_file():
            raise RuntimeError("Desktop icon is missing.")

        subprocess.run([current / "runtime/bin/java", "-version"], env=env, check=True, timeout=10)
        subprocess.run([current / "lib/herdr/bin/herdr", "--version"], env=env, check=True, timeout=10)
        workspace = root / "workspace"
        workspace.mkdir()
        verify_window(launcher, workspace, env)
    print("Release install and launch smoke test passed.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("releases", type=Path)
    smoke_install(parser.parse_args().releases.resolve())
