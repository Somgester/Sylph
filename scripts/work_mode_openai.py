"""Translate OpenAI Responses API events into Work Mode code and explanations."""

from work_mode_provider_stream import SYSTEM_PROMPT, decode_lines, open_stream


def openai_provider(prompt, *, api_key, model):
    payload = {
        "model": model,
        "instructions": SYSTEM_PROMPT,
        "input": prompt,
        "max_output_tokens": 2048,
        "stream": True,
        "store": False,
    }
    with open_stream("api.openai.com", "/v1/responses", payload, {"Authorization": f"Bearer {api_key}"}) as events:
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
