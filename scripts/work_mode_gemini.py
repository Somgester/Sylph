"""Translate Gemini streaming events into Work Mode code and explanations."""

from urllib.parse import quote

from work_mode_provider_stream import SYSTEM_PROMPT, decode_lines, open_stream


def gemini_provider(prompt, *, api_key, model):
    payload = {
        "systemInstruction": {"parts": [{"text": SYSTEM_PROMPT}]},
        "contents": [{"role": "user", "parts": [{"text": prompt}]}],
        "generationConfig": {"candidateCount": 1, "maxOutputTokens": 2048},
    }
    path = f"/v1beta/models/{quote(model.removeprefix('models/'), safe='')}:streamGenerateContent?alt=sse"
    with open_stream("generativelanguage.googleapis.com", path, payload, {"x-goog-api-key": api_key}) as events:
        yield from decode_lines(gemini_text(events))


def gemini_text(events):
    for event in events:
        if "error" in event or event.get("promptFeedback", {}).get("blockReason"):
            raise ValueError("Gemini did not return a code response")
        for candidate in event.get("candidates", []):
            reason = candidate.get("finishReason")
            if reason and reason != "STOP":
                raise ValueError("Gemini response did not finish normally")
            for part in candidate.get("content", {}).get("parts", []):
                if "text" in part and not part.get("thought"):
                    yield part["text"]
            if reason == "STOP":
                return
    raise ValueError("Gemini stream ended without a completion event")
