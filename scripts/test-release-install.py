#!/usr/bin/env python3
"""Install release assets and launch Sylph under an isolated X display."""

import argparse
import configparser
import http.client
import json
import os
import select
from contextlib import closing
from pathlib import Path
import subprocess
import tempfile
import time
from urllib.parse import urlsplit


def find_work_mode_child(app_pid, interpreter):
    # ProcessBuilder may start Python from a Java thread other than the process leader.
    for thread_children in Path(f"/proc/{app_pid}/task").glob("*/children"):
        try:
            children = thread_children.read_text().split()
        except FileNotFoundError:
            continue
        for child in children:
            if Path(f"/proc/{child}/exe").resolve() == interpreter:
                return child
    return None


def verify_window(launcher, workspace, env, voice_defaults):
    interpreter = (launcher.resolve().parents[1] / "python/bin/python3").resolve()
    work_mode_child = None
    with tempfile.TemporaryFile() as log:
        with subprocess.Popen([launcher, "."], cwd=workspace, env=env, stdout=log, stderr=log) as app:
            try:
                deadline = time.monotonic() + 25
                while app.poll() is None and time.monotonic() < deadline:
                    windows = subprocess.check_output(["xwininfo", "-root", "-tree"], env=env,
                                                      encoding="utf-8", errors="replace", timeout=3)
                    if '"Sylph": ("dev.somgester.sylph.EditorApp"' in windows:
                        work_mode_child = find_work_mode_child(app.pid, interpreter)
                        if work_mode_child is None:
                            raise RuntimeError("Sylph did not start the bundled Work Mode server on launch.")
                        process_env = Path(f"/proc/{app.pid}/environ").read_bytes().split(b"\0")
                        for key, value in voice_defaults.items():
                            if os.fsencode(f"{key}={value}") not in process_env:
                                raise RuntimeError(f"The installed launcher did not set {key}.")
                        break
                    time.sleep(0.2)
                else:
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
                        app.wait(timeout=5)
    # The server exits on stdin EOF even if the JVM did not run its normal shutdown path.
    if work_mode_child is not None:
        deadline = time.monotonic() + 5
        child_exe = Path(f"/proc/{work_mode_child}/exe")
        while child_exe.resolve() == interpreter and time.monotonic() < deadline:
            time.sleep(0.1)
        if child_exe.resolve() == interpreter:
            raise RuntimeError("The bundled Work Mode server stayed running after Sylph exited.")


def verify_work_mode_server(launcher, workspace, env):
    server_env = {key: value for key, value in env.items() if not key.startswith("SYLPH_WORK_MODE_")}
    # An invalid Python home confirms the launcher isolates the bundled runtime.
    server_env["PYTHONHOME"] = str(workspace / "unavailable-python-home")
    with subprocess.Popen([launcher, "--work-mode-server", "--port", "0"], cwd=workspace,
                          env=server_env, stdout=subprocess.PIPE, text=True) as server:
        try:
            if not select.select([server.stdout], [], [], 5)[0]:
                raise RuntimeError("The bundled Work Mode server did not start.")
            banner = server.stdout.readline().strip()
            endpoint = urlsplit(banner.rsplit(" ", 1)[-1])
            if (endpoint.scheme, endpoint.hostname, endpoint.path) != ("http", "127.0.0.1", "/work"):
                raise RuntimeError(f"Unexpected bundled Work Mode server startup message: {banner}")
            interpreter = launcher.resolve().parents[1] / "python/bin/python3"
            if Path(f"/proc/{server.pid}/exe").resolve() != interpreter.resolve():
                raise RuntimeError("The installed launcher did not use the bundled Python runtime.")
            with closing(http.client.HTTPConnection(endpoint.hostname, endpoint.port, timeout=5)) as client:
                client.request("POST", endpoint.path, '{"prompt":"Sylph"}', {"Content-Type": "application/json"})
                with client.getresponse() as response:
                    if response.status != 200:
                        raise RuntimeError(f"Bundled Work Mode server returned HTTP {response.status}.")
                    events = [json.loads(line) for line in response.read().splitlines()]
            if [event.get("type") for event in events] != ["line", "line", "done"]:
                raise RuntimeError("The bundled Work Mode server did not stream a complete demo response.")
        finally:
            server.terminate()
            try:
                server.wait(timeout=5)
            except subprocess.TimeoutExpired:
                server.kill()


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
        for variable in ("SYLPH_WORK_MODE_URL", "SYLPH_WORK_MODE_BIFROST_URL", "SYLPH_WORK_MODE_ACCESS_TOKEN"):
            env.pop(variable, None)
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

        voice = current / "voice"
        voice_defaults = {
            "SYLPH_STT_EXECUTABLE": voice.resolve() / "whisper-cli",
            "SYLPH_STT_MODEL": voice.resolve() / "ggml-tiny.en-q5_1.bin",
            "SYLPH_TTS_EXECUTABLE": voice.resolve() / "espeak-ng",
        }
        for key in voice_defaults:
            env[key] = str(root / "missing-voice-override")
        audio = root / "sample.wav"
        transcript = root / "sample"
        subprocess.run([voice / "espeak-ng", "--stdin", "-w", audio], input="This is a voice test.",
                       text=True, env=env, check=True, timeout=10)
        subprocess.run([voice / "whisper-cli", "-t", "2", "--model", voice / "ggml-tiny.en-q5_1.bin", "--file", audio,
                        "--output-txt", "--output-file", transcript, "--no-prints", "--no-timestamps"],
                       env=env, check=True, timeout=60)
        if not transcript.with_suffix(".txt").read_text(encoding="utf-8").strip():
            raise RuntimeError("Bundled Whisper CLI produced an empty transcript.")

        workspace = root / "workspace"
        workspace.mkdir()
        verify_work_mode_server(launcher, workspace, env)
        verify_window(launcher, workspace, env, voice_defaults)
    print("Release install and launch smoke test passed.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("releases", type=Path)
    smoke_install(parser.parse_args().releases.resolve())
