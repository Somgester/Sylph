#!/usr/bin/env python3
"""Local Work Mode streaming backend."""

import argparse
import json
import os
from contextlib import closing
from functools import partial
from http.client import HTTPException
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from work_mode_claude import claude_provider
from work_mode_gemini import gemini_provider
from work_mode_openai import openai_provider


PROVIDERS = {
    "claude": (claude_provider, "ANTHROPIC_API_KEY", "SYLPH_CLAUDE_MODEL"),
    "openai": (openai_provider, "OPENAI_API_KEY", "SYLPH_OPENAI_MODEL"),
    "gemini": (gemini_provider, "GEMINI_API_KEY", "SYLPH_GEMINI_MODEL"),
}


def demo_provider(prompt):
    characters = len(prompt)
    units = len(prompt.encode("utf-16-le")) // 2
    yield f"int characters = {characters};", "Count the Unicode code points in your prompt."
    yield f"int utf16Units = {units};", "Count the UTF-16 units Java uses to represent your prompt."


def handler_for(provider):
    class WorkModeHandler(BaseHTTPRequestHandler):
        def setup(self):
            self.request.settimeout(10)
            super().setup()

        def do_POST(self):
            if self.path != "/work":
                self.send_error(404)
                return
            if self.headers.get_all("Host") != [f"127.0.0.1:{self.server.server_port}"] or "Origin" in self.headers:
                self.send_error(403)
                return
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
            except (ValueError, TimeoutError):
                self.send_error(400)
                return

            self.send_response(200)
            self.send_header("Content-Type", "application/x-ndjson; charset=utf-8")
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            try:
                with closing(provider(prompt.strip())) as lines:
                    for number, (code, explanation) in enumerate(lines, start=1):
                        if number > 500 or not isinstance(code, str) or "\r" in code or "\n" in code:
                            raise ValueError("Invalid provider output")
                        if explanation is not None and not isinstance(explanation, str):
                            raise ValueError("Invalid explanation")
                        self.write_event(dict(type="line", line=number, code=code, explanation=explanation))
                self.write_event(dict(type="done"))
            except (OSError, ValueError, HTTPException, KeyError, TypeError, AttributeError):
                # An incomplete stream tells the client that the response failed.
                return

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
    parser.add_argument("--provider", choices=("demo", *PROVIDERS), default="demo")
    args = parser.parse_args()
    provider = demo_provider
    if args.provider in PROVIDERS:
        selected, key_variable, model_variable = PROVIDERS[args.provider]
        api_key = os.environ.get(key_variable, "").strip()
        model = os.environ.get(model_variable, "").strip()
        if not api_key or not model:
            parser.error(f"{args.provider} mode requires {key_variable} and {model_variable}.")
        provider = partial(selected, api_key=api_key, model=model)
    with ThreadingHTTPServer(("127.0.0.1", args.port), handler_for(provider)) as server:
        print(f"Sylph Work Mode ({args.provider}) listening at http://127.0.0.1:{server.server_port}/work", flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass


if __name__ == "__main__":
    main()
