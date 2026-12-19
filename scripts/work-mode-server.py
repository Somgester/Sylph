#!/usr/bin/env python3
"""Local Work Mode streaming backend."""

import argparse
import hmac
import json
import os
import re
import sys
from contextlib import closing
from functools import partial
from http.client import HTTPException
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import BoundedSemaphore, Thread
from time import monotonic

from work_mode_claude import claude_provider
from work_mode_gemini import gemini_provider
from work_mode_openai import bifrost_provider, openai_provider
from work_mode_provider_stream import ProviderHttpError


PROVIDERS = {
    "claude": claude_provider,
    "gemini": gemini_provider,
    "openai": openai_provider,
}

EFFORT_GUIDANCE = {
    "low": "Keep the solution and explanations brief.",
    "medium": "",
    "high": "Explain key decisions and important edge cases.",
    "max": "Consider alternatives and explain trade-offs and verification.",
    "somgester": "Evaluate alternatives, compatibility, failure cases, and verification before choosing an approach.",
}

MODEL_ID = re.compile(r"(?:models/)?[A-Za-z0-9._:-]{1,128}")
BIFROST_MODEL_ID = re.compile(r"(?=.{1,128}\Z)[A-Za-z0-9._:-]+(?:/[A-Za-z0-9._:-]+)*")

ACCESS_TOKEN = re.compile(r"[A-Za-z0-9_-]{32,256}")

DEFAULT_MAX_ACTIVE_REQUESTS = 4
BIFROST_ERRORS = {401: "invalid_key", 403: "access_denied", 429: "usage_limit"}


def effort_model(value, model_pattern=MODEL_ID):
    tier, _, model = value.partition("=")
    if tier not in EFFORT_GUIDANCE or not model_pattern.fullmatch(model):
        raise argparse.ArgumentTypeError("expected TIER=MODEL with a valid Work Mode tier and model ID")
    return tier, model


def demo_provider(prompt):
    characters = len(prompt)
    units = len(prompt.encode("utf-16-le")) // 2
    yield f"int characters = {characters};", "Count the Unicode code points in your prompt."
    yield f"int utf16Units = {units};", "Count the UTF-16 units Java uses to represent your prompt."


def handler_for(provider, *, provider_name="demo", effort_models=None,
                max_active_requests=DEFAULT_MAX_ACTIVE_REQUESTS, log_usage=False, access_token=None,
                gateway_host=None):
    if access_token is not None and not ACCESS_TOKEN.fullmatch(access_token):
        raise ValueError("SYLPH_WORK_MODE_ACCESS_TOKEN must contain 32 to 256 URL-safe characters")
    if access_token is None and (provider_name == "managed" or (provider_name == "bifrost" and provider is None)):
        raise ValueError("Set SYLPH_WORK_MODE_ACCESS_TOKEN to use a Bifrost URL from Account Settings")
    if provider_name == "managed":
        routes = {f"/work/{name}": (name, adapter) for name, adapter in PROVIDERS.items()}
        routes.update({"/work": ("demo", demo_provider), "/work/bifrost": ("bifrost", provider)})
    else:
        route = "/work" if provider_name == "demo" else f"/work/{provider_name}"
        routes = {route: (provider_name, provider)}
    model_overrides = dict(effort_models or {})
    active = BoundedSemaphore(max_active_requests)

    class WorkModeHandler(BaseHTTPRequestHandler):
        def setup(self):
            self.request.settimeout(10)
            super().setup()

        def local_request_allowed(self):
            if self.headers.get_all("Host") != [f"127.0.0.1:{self.server.server_port}"] or "Origin" in self.headers:
                self.send_error(403)
                return False
            if access_token is not None:
                tokens = self.headers.get_all("X-Sylph-Work-Token") or []
                if (len(tokens) != 1 or not ACCESS_TOKEN.fullmatch(tokens[0])
                        or not hmac.compare_digest(tokens[0], access_token)):
                    self.send_response(401)
                    self.send_header("WWW-Authenticate", "SylphLocal")
                    self.send_header("Cache-Control", "no-store")
                    self.send_header("Content-Length", "0")
                    self.end_headers()
                    return False
            return True

        def do_GET(self):
            if self.path != "/work/bifrost" or self.path not in routes:
                self.send_error(404)
                return
            if self.local_request_allowed():
                self.send_response(204)
                if gateway_host is not None:
                    self.send_header("X-Sylph-Bifrost-Host", gateway_host)
                elif provider is None:
                    self.send_header("X-Sylph-Bifrost-URL-Input", "session")
                self.send_header("Cache-Control", "no-store")
                self.end_headers()

        def do_POST(self):
            session_gateway = self.path == "/work/bifrost/session"
            route = "/work/bifrost" if session_gateway else self.path
            if route not in routes:
                self.send_error(404)
                return
            if not self.local_request_allowed():
                return
            name, selected = routes[route]
            if self.headers.get_content_type() != "application/json":
                self.send_error(415)
                return
            try:
                lengths = self.headers.get_all("Content-Length") or []
                if len(lengths) != 1 or "Transfer-Encoding" in self.headers:
                    raise ValueError("Invalid request framing")
                size = int(lengths[0])
                if not 1 <= size <= 32_768:
                    self.send_error(413)
                    return
                body = self.rfile.read(size)
                if len(body) != size:
                    raise ValueError("Incomplete body")
                data = json.loads(body.decode("utf-8"))
                prompt = data.get("prompt") if isinstance(data, dict) else None
                if not isinstance(prompt, str) or not prompt.strip() or len(prompt) > 4000:
                    raise ValueError("Invalid prompt")
                prompt.encode("utf-8")
                effort = data.get("effort", "medium")
                if not isinstance(effort, str) or effort not in EFFORT_GUIDANCE:
                    raise ValueError("Invalid effort")
            except (ValueError, TimeoutError):
                self.send_error(400)
                return

            if session_gateway:
                bases = self.headers.get_all("X-Sylph-Bifrost-Base-URL") or []
                try:
                    if len(bases) != 1 or not 1 <= len(bases[0]) <= 2048:
                        raise ValueError("Invalid Bifrost base URL")
                    selected = bifrost_provider(bases[0], base_url=True)
                except ValueError:
                    self.send_error(422, "Check the Bifrost base URL in Sylph Account Settings")
                    return
                if provider is not None and selected != provider:
                    self.send_error(409, "Bifrost URL differs from the local server configuration")
                    return
            if selected is None:
                self.send_error(422, "Set the Bifrost base URL in Sylph Account Settings")
                return
            prompt = prompt.strip()
            if name != "demo":
                model_pattern = BIFROST_MODEL_ID if name == "bifrost" else MODEL_ID
                auth = self.headers.get_all("Authorization") or []
                models = self.headers.get_all("X-Sylph-Model") or []
                if len(auth) != 1 or not re.fullmatch(r"Bearer [!-~]{1,512}", auth[0]):
                    self.send_error(401, "Set a provider key in Sylph Account settings")
                    return
                if len(models) != 1 or not model_pattern.fullmatch(models[0]):
                    self.send_error(400, "Set a provider model in Sylph Account settings")
                    return
                model = model_overrides.get(effort, models[0]) if "effort" in data else models[0]
                selected = partial(selected, api_key=auth[0][7:], model=model)
                if guidance := EFFORT_GUIDANCE[effort]:
                    prompt = f"{guidance}\n\n{prompt}"
            started = monotonic()
            acquired = active.acquire(blocking=False)
            outcome = "failed" if acquired else "busy"
            try:
                if not acquired:
                    self.send_error(429, "Work Mode is busy")
                elif self.stream_response(selected, prompt, name):
                    outcome = "completed"
            finally:
                if acquired:
                    active.release()
                if log_usage:
                    event = {
                        "provider": name,
                        "effort": effort,
                        "outcome": outcome,
                        "duration_ms": int((monotonic() - started) * 1000),
                    }
                    self.log_message("work-mode-usage %s", json.dumps(event, separators=(",", ":")))

        def stream_response(self, selected, prompt, name):
            try:
                self.send_response(200)
                self.send_header("Content-Type", "application/x-ndjson; charset=utf-8")
                self.send_header("Cache-Control", "no-store")
                self.end_headers()
                try:
                    with closing(selected(prompt)) as lines:
                        for number, (code, explanation) in enumerate(lines, start=1):
                            if number > 500 or not isinstance(code, str) or "\r" in code or "\n" in code:
                                raise ValueError("Invalid provider output")
                            if explanation is not None and not isinstance(explanation, str):
                                raise ValueError("Invalid explanation")
                            self.write_event(dict(type="line", line=number, code=code, explanation=explanation))
                except ProviderHttpError as rejected:
                    if name == "bifrost" and (error := BIFROST_ERRORS.get(rejected.status)) is not None:
                        self.write_event(dict(type="error", error=error))
                    return False
                self.write_event(dict(type="done"))
            except (OSError, ValueError, HTTPException, KeyError, TypeError, AttributeError):
                # An incomplete stream tells the client that the response failed.
                return False
            return True

        def write_event(self, event):
            payload = json.dumps(event, ensure_ascii=False, separators=(",", ":"))
            if len(payload.encode("utf-16-le")) > 8192 * 2:
                raise ValueError("Oversized event")
            self.wfile.write(payload.encode("utf-8") + b"\n")
            self.wfile.flush()

    return WorkModeHandler


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--provider", choices=("demo", *PROVIDERS, "bifrost", "managed"), default="demo")
    parser.add_argument("--effort-model", metavar="TIER=MODEL", action="append", default=[],
                        help="use a specific model for a Work Mode effort tier (repeatable)")
    parser.add_argument("--max-active-requests", type=int, default=DEFAULT_MAX_ACTIVE_REQUESTS,
                        help="maximum simultaneous responses (default: %(default)s)")
    parser.add_argument("--log-usage", action="store_true",
                        help="log response outcomes and durations to standard error")
    args = parser.parse_args()
    if args.max_active_requests < 1:
        parser.error("--max-active-requests must be positive")
    model_pattern = BIFROST_MODEL_ID if args.provider == "bifrost" else MODEL_ID
    try:
        effort_models = dict(effort_model(value, model_pattern) for value in args.effort_model)
    except argparse.ArgumentTypeError as invalid:
        parser.error(str(invalid))
    if len(effort_models) != len(args.effort_model):
        parser.error("configure each effort tier only once")
    if effort_models and args.provider in {"demo", "managed"}:
        parser.error("--effort-model requires a single named AI provider")
    try:
        gateway_host = None
        if args.provider in {"bifrost", "managed"}:
            configured_url = os.environ.get("SYLPH_WORK_MODE_BIFROST_URL")
            provider = bifrost_provider(configured_url) if configured_url is not None else None
            gateway_host = provider.host if provider is not None else None
        else:
            provider = PROVIDERS.get(args.provider, demo_provider)
        handler = handler_for(provider, provider_name=args.provider,
                              effort_models=effort_models, max_active_requests=args.max_active_requests,
                              log_usage=args.log_usage, access_token=os.environ.get("SYLPH_WORK_MODE_ACCESS_TOKEN"),
                              gateway_host=gateway_host)
    except ValueError as invalid:
        parser.error(str(invalid))
    with ThreadingHTTPServer(("127.0.0.1", args.port), handler) as server:
        if args.provider == "managed":
            def stop_when_app_exits():
                sys.stdin.buffer.read(1)
                server.shutdown()

            Thread(target=stop_when_app_exits, daemon=True).start()
            print(server.server_port, flush=True)
        else:
            path = "/work" if args.provider == "demo" else f"/work/{args.provider}"
            print(f"Sylph Work Mode ({args.provider}) listening at http://127.0.0.1:{server.server_port}{path}",
                  flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass


if __name__ == "__main__":
    main()
