"""Shared HTTPS transport and line decoding for Work Mode providers."""

import http.client
import json
from contextlib import contextmanager


SYSTEM_PROMPT = (
    "You are the coding assistant in Sylph Work Mode. "
    "Output only newline-delimited JSON objects, one per source-code line. "
    'Each object has a "code" string with no embedded newline and an optional '
    '"explanation" string for that line. Preserve code indentation. '
    "Explain in plain language. Do not use Markdown fences. "
    "For a greeting, clarification, or a request you cannot fulfill, use an "
    "empty code string and put your response in the explanation."
)


class ProviderHttpError(ValueError):
    def __init__(self, status):
        super().__init__("Provider did not return a message stream")
        self.status = status


@contextmanager
def open_stream(host, path, payload, headers):
    connection = http.client.HTTPSConnection(host, timeout=20)
    try:
        connection.request("POST", path, json.dumps(payload).encode("utf-8"), {
            "Content-Type": "application/json",
            "Accept": "text/event-stream",
            **headers,
        })
        with connection.getresponse() as response:
            if response.status != 200:
                raise ProviderHttpError(response.status)
            if response.headers.get_content_type() != "text/event-stream":
                raise ValueError("Provider did not return a message stream")
            yield read_events(response)
    finally:
        connection.close()


def decode_lines(chunks):
    pending = ""
    for chunk in chunks:
        if not isinstance(chunk, str):
            raise ValueError("Invalid provider text delta")
        pending += chunk
        while "\n" in pending:
            line, pending = pending.split("\n", 1)
            if line.strip():
                yield parse_line(line)
        if len(pending) > 8192:
            raise ValueError("Provider returned an oversized code line")
    if pending.strip():
        yield parse_line(pending)


def read_events(response):
    parts = []
    size = 0
    while raw := response.readline(65_537):
        if len(raw) > 65_536:
            raise ValueError("Oversized provider stream event")
        line = raw.rstrip(b"\r\n")
        if not line:
            if parts:
                event = json.loads(b"\n".join(parts))
                if not isinstance(event, dict):
                    raise ValueError("Invalid provider stream event")
                yield event
                parts.clear()
                size = 0
        elif line.startswith(b"data:"):
            size += len(line)
            if size > 65_536:
                raise ValueError("Oversized provider stream event")
            parts.append(line[5:].lstrip())


def parse_line(line):
    if len(line) > 8192:
        raise ValueError("Provider returned an oversized code line")
    value = json.loads(line)
    if not isinstance(value, dict) or not isinstance(value.get("code"), str):
        raise ValueError("Expected a code object from the provider")
    explanation = value.get("explanation")
    # Explanation-only replies need a visible row in the current code-first UI.
    code = value["code"] or ("// Select this line to read the reply" if explanation else "")
    return code, explanation
