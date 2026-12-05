"""Translate Claude Messages API events into Work Mode code and explanations."""

from work_mode_provider_stream import SYSTEM_PROMPT, decode_lines, open_stream


def claude_provider(prompt, *, api_key, model):
    payload = {
        "model": model,
        "max_tokens": 2048,
        "stream": True,
        "system": SYSTEM_PROMPT,
        "messages": [{"role": "user", "content": prompt}],
    }
    headers = {"x-api-key": api_key, "anthropic-version": "2023-06-01"}
    with open_stream("api.anthropic.com", "/v1/messages", payload, headers) as events:
        yield from decode_lines(claude_text(events))


def claude_text(events):
    stop_reason = None
    for event in events:
        event_type = event.get("type")
        if event_type == "error":
            raise ValueError("Claude stream failed")
        if event_type == "message_delta":
            stop_reason = event["delta"]["stop_reason"]
        elif event_type == "message_stop":
            if stop_reason != "end_turn":
                raise ValueError("Claude response did not finish normally")
            return
        elif event_type == "content_block_delta" and event["delta"]["type"] == "text_delta":
            yield event["delta"]["text"]
    raise ValueError("Claude stream ended without a completion event")
