"""Translate OpenAI Responses API events into Work Mode code and explanations."""

import re
from dataclasses import dataclass
from urllib.parse import urlsplit

from work_mode_provider_stream import SYSTEM_PROMPT, decode_lines, open_stream


def openai_provider(prompt, *, api_key, model):
    yield from responses_provider(prompt, api_key=api_key, model=model,
                                  host="api.openai.com", path="/v1/responses")


@dataclass(frozen=True)
class BifrostEndpoint:
    host: str
    path: str

    def __call__(self, prompt, *, api_key, model):
        return responses_provider(prompt, api_key=api_key, model=model, host=self.host, path=self.path)


def bifrost_provider(endpoint, *, base_url=False):
    """Bind the provider to the operator's full HTTPS Responses endpoint."""
    invalid_endpoint = "Bifrost requires a full HTTPS Responses URL without credentials, query, or fragment"
    if not isinstance(endpoint, str) or not re.fullmatch(r"[!-~]+", endpoint) or any(c in endpoint for c in "\\?#"):
        raise ValueError(invalid_endpoint)
    try:
        url = urlsplit(endpoint)
        port = url.port
    except ValueError:
        raise ValueError(invalid_endpoint) from None
    if (url.scheme != "https" or not url.hostname or url.username is not None
            or url.netloc.endswith(":") or port == 0 or url.path.startswith("//")):
        raise ValueError(invalid_endpoint)
    path = url.path
    if base_url:
        path = path.rstrip("/")
        if not path.endswith("/responses"):
            path += "/responses"
    if path in {"", "/"}:
        raise ValueError(invalid_endpoint)
    return BifrostEndpoint(url.netloc, path)


def responses_provider(prompt, *, api_key, model, host, path):
    payload = {
        "model": model,
        "instructions": SYSTEM_PROMPT,
        "input": prompt,
        "max_output_tokens": 2048,
        "stream": True,
        "store": False,
    }
    with open_stream(host, path, payload, {"Authorization": f"Bearer {api_key}"}) as events:
        yield from decode_lines(openai_text(events))


def openai_text(events):
    for event in events:
        event_type = event.get("type")
        if event_type == "response.output_text.delta":
            yield event["delta"]
        elif event_type == "response.completed":
            return
        elif event_type in {"response.failed", "response.incomplete", "response.refusal.done", "error"}:
            raise ValueError("OpenAI response did not finish normally")
    raise ValueError("OpenAI stream ended without a completion event")
