import argparse
import http.client
import io
import json
import os
import runpy
import select
import subprocess
import sys
import threading
import unittest
from contextlib import closing
from email.message import Message
from http.server import ThreadingHTTPServer
from pathlib import Path
from unittest.mock import patch

from work_mode_claude import claude_provider, claude_text
from work_mode_gemini import gemini_provider, gemini_text
from work_mode_openai import bifrost_provider, openai_provider, openai_text
from work_mode_provider_stream import decode_lines, read_events


BACKEND = runpy.run_path(Path(__file__).with_name("work-mode-server.py"))


class WorkModeServerTest(unittest.TestCase):
    def setUp(self):
        self.release = threading.Event()

        def provider(prompt):
            yield from BACKEND["demo_provider"](prompt)
            self.release.wait(5)

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), BACKEND["handler_for"](provider))
        self.worker = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.worker.start()
        self.connection = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=3)

    def tearDown(self):
        self.release.set()
        self.connection.close()
        self.server.shutdown()
        self.server.server_close()
        self.worker.join()

    def post(self, body, **headers):
        self.connection.request("POST", "/work", body, {"Content-Type": "application/json", **headers})
        return self.connection.getresponse()

    def test_flushes_ordered_lines_before_provider_finishes(self):
        with self.post(json.dumps({"prompt": "A😀"})) as response:
            self.assertEqual(200, response.status)
            self.assertEqual("application/x-ndjson; charset=utf-8", response.getheader("Content-Type"))
            first = json.loads(response.readline())
            self.assertEqual((1, "int characters = 2;"), (first["line"], first["code"]))
            second = json.loads(response.readline())
            self.assertEqual((2, "int utf16Units = 3;"), (second["line"], second["code"]))
            self.release.set()
            self.assertEqual({"type": "done"}, json.loads(response.readline()))
            self.assertEqual(b"", response.read())

    def test_rejects_invalid_prompts_and_browser_origins(self):
        for body, headers, status in [
            ('{"prompt":" "}', {}, 400),
            ('{"prompt":"test","effort":[]}', {}, 400),
            ('{"prompt":"test","effort":"unknown"}', {}, 400),
            ('{"prompt":"\\ud800"}', {}, 400),
            ('{"prompt":"test"}', {"Origin": "https://example.test"}, 403),
            ('{"prompt":"test"}', {"Host": "other.test"}, 403),
            ('{"prompt":"test"}', {"Content-Type": "text/plain"}, 415),
        ]:
            with self.subTest(status=status), self.post(body, **headers) as response:
                self.assertEqual(status, response.status)
                response.read()

    def test_rejects_requests_at_capacity_and_accepts_them_after_completion(self):
        prompts = []

        def provider(prompt):
            prompts.append(prompt)
            yield "int result = 1;", "Example"
            self.release.wait(5)

        self.server.RequestHandlerClass = BACKEND["handler_for"](provider, max_active_requests=1)
        with self.post('{"prompt":"first"}') as first:
            self.assertEqual(200, first.status)
            self.assertEqual("line", json.loads(first.readline())["type"])
            with closing(http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=3)) as second:
                second.request("POST", "/work", '{"prompt":"second"}', {"Content-Type": "application/json"})
                with second.getresponse() as rejected:
                    self.assertEqual(429, rejected.status)
                    rejected.read()
            self.assertEqual(["first"], prompts)
            self.release.set()
            self.assertEqual({"type": "done"}, json.loads(first.readline()))
            self.assertEqual(b"", first.read())
        with self.post('{"prompt":"retry"}') as retry:
            self.assertEqual(200, retry.status)
            self.assertEqual({"type": "done"}, json.loads(retry.read().splitlines()[-1]))
        self.assertEqual(["first", "retry"], prompts)

    def test_each_provider_uses_only_the_credentials_for_each_request(self):
        def provider(prompt, *, api_key, model):
            yield "int result = 1;", f"{prompt} / {model}"
            received.append(api_key)

        received = []
        for name in BACKEND["PROVIDERS"]:
            with self.subTest(provider=name):
                received.clear()
                self.server.RequestHandlerClass = BACKEND["handler_for"](
                    provider, provider_name=name, effort_models={"somgester": "fixture-somgester"})
                for key, expected in [(None, 401), ("fixture-first", 200), ("fixture-second", 200), (None, 401)]:
                    headers = {"Content-Type": "application/json", "X-Sylph-Model": "fixture-model"}
                    if key:
                        headers["Authorization"] = f"Bearer {key}"
                    effort = {"effort": "somgester"} if key == "fixture-second" else {}
                    self.connection.request("POST", f"/work/{name}", json.dumps({"prompt": "Java", **effort}), headers)
                    with self.connection.getresponse() as response:
                        self.assertEqual(expected, response.status)
                        body = response.read()
                        if key:
                            self.assertNotIn(key.encode(), body)
                            self.assertEqual({"type": "done"}, json.loads(body.splitlines()[-1]))
                            explanation = json.loads(body.splitlines()[0])["explanation"]
                            guidance = BACKEND["EFFORT_GUIDANCE"]["somgester"] + "\n\n" if effort else ""
                            expected_model = "fixture-somgester" if effort else "fixture-model"
                            self.assertEqual(f"{guidance}Java / {expected_model}", explanation)
                self.assertEqual(["fixture-first", "fixture-second"], received)

    def test_usage_logs_only_response_metadata(self):
        def provider(prompt, *, api_key, model):
            if prompt.endswith("private prompt that will fail"):
                raise ValueError("private provider error")
            yield "int result = 1;", "private explanation"

        handler = BACKEND["handler_for"](provider, provider_name="openai", log_usage=True)
        logs = []
        handler.log_message = lambda _handler, message, *args: logs.append(message % args)
        self.server.RequestHandlerClass = handler
        headers = {
            "Content-Type": "application/json",
            "Authorization": "Bearer private-key",
            "X-Sylph-Model": "private-model",
        }
        for prompt in ("private prompt", "private prompt that will fail"):
            payload = json.dumps({"prompt": prompt, "effort": "somgester"})
            self.connection.request("POST", "/work/openai", payload, headers)
            with self.connection.getresponse() as response:
                response.read()
        events = [json.loads(line.removeprefix("work-mode-usage ")) for line in logs
                  if line.startswith("work-mode-usage ")]
        self.assertEqual(["completed", "failed"], [event["outcome"] for event in events])
        for event in events:
            self.assertGreaterEqual(event.pop("duration_ms"), 0)
            self.assertEqual({"provider": "openai", "effort": "somgester", "outcome": event["outcome"]}, event)

    def test_local_access_token_blocks_requests_before_provider_runs(self):
        token = "fixture-access-token-for-work-mode"
        prompts = []

        def provider(prompt):
            prompts.append(prompt)
            yield "int result = 1;", "Example"

        self.server.RequestHandlerClass = BACKEND["handler_for"](provider, access_token=token)
        for headers in ({}, {"X-Sylph-Work-Token": "incorrect"}):
            with self.post('{"prompt":"first"}', **headers) as response:
                self.assertEqual(401, response.status)
                self.assertEqual("SylphLocal", response.getheader("WWW-Authenticate"))
                self.assertEqual(b"", response.read())
        with self.post('{"prompt":"allowed"}', **{"X-Sylph-Work-Token": token}) as response:
            self.assertEqual(200, response.status)
            self.assertEqual({"type": "done"}, json.loads(response.read().splitlines()[-1]))
        self.assertEqual(["allowed"], prompts)

    def test_effort_model_argument_accepts_only_known_tiers_and_model_ids(self):
        parse = BACKEND["effort_model"]
        self.assertEqual(("somgester", "models/fixture"), parse("somgester=models/fixture"))
        for value in ("unknown=fixture", "somgester", "somgester=", "high=bad model"):
            with self.subTest(value=value), self.assertRaises(argparse.ArgumentTypeError):
                parse(value)

    def test_managed_server_shares_one_loopback_port_and_stops_when_stdin_closes(self):
        script = Path(__file__).with_name("work-mode-server.py")
        token = "fixture-access-token-for-work-mode"
        env = dict(os.environ, SYLPH_WORK_MODE_ACCESS_TOKEN=token)
        env.pop("SYLPH_WORK_MODE_BIFROST_URL", None)
        with subprocess.Popen([sys.executable, "-B", script, "--provider", "managed", "--port", "0"],
                              env=env, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as server:
            try:
                self.assertTrue(select.select([server.stdout], [], [], 5)[0])
                port = int(server.stdout.readline())
                with closing(http.client.HTTPConnection("127.0.0.1", port, timeout=3)) as client:
                    for route, status in (("/work", 200), ("/work/openai", 401), ("/work/claude", 401),
                                          ("/work/gemini", 401), ("/work/bifrost/session", 422)):
                        headers = {"Content-Type": "application/json", "X-Sylph-Work-Token": token}
                        client.request("POST", route, '{"prompt":"demo"}', headers)
                        with client.getresponse() as response:
                            self.assertEqual(status, response.status)
                            response.read()
                    client.request("GET", "/work/bifrost")
                    with client.getresponse() as response:
                        self.assertEqual(401, response.status)
                        response.read()
                server.stdin.close()
                self.assertEqual(0, server.wait(timeout=3))
            finally:
                if server.poll() is None:
                    server.kill()

    def test_bifrost_server_requires_a_fixed_https_endpoint_or_local_access_token(self):
        script = Path(__file__).with_name("work-mode-server.py")
        for url in (None, "http://gateway.example/responses"):
            env = os.environ.copy()
            env.pop("SYLPH_WORK_MODE_BIFROST_URL", None)
            env.pop("SYLPH_WORK_MODE_ACCESS_TOKEN", None)
            if url:
                env["SYLPH_WORK_MODE_BIFROST_URL"] = url
            with self.subTest(url=url):
                result = subprocess.run([sys.executable, "-B", str(script), "--provider", "bifrost", "--port", "0"],
                                        env=env, capture_output=True, text=True, timeout=5)
                self.assertEqual(2, result.returncode)
                self.assertIn("Bifrost requires a full HTTPS Responses URL" if url else "SYLPH_WORK_MODE_ACCESS_TOKEN",
                              result.stderr)

    def test_bifrost_session_url_requires_local_auth_and_preserves_the_base_path(self):
        token = "fixture-access-token-for-work-mode"
        self.server.RequestHandlerClass = BACKEND["handler_for"](None, provider_name="bifrost", access_token=token)
        headers = {"Content-Type": "application/json", "Authorization": "Bearer fixture-key",
                   "X-Sylph-Model": "fixture-model", "X-Sylph-Bifrost-Base-URL": "https://gateway.example/team/openai/v1"}
        with patch("work_mode_provider_stream.http.client.HTTPSConnection") as connect:
            for route, extra, expected in (
                ("/work/bifrost/session", {}, 401),
                ("/work/bifrost", {"X-Sylph-Work-Token": token}, 422),
                ("/work/bifrost/session", {"X-Sylph-Work-Token": token,
                                          "X-Sylph-Bifrost-Base-URL": "http://gateway.example"}, 422),
            ):
                self.connection.request("POST", route, '{"prompt":"test"}', {**headers, **extra})
                with self.connection.getresponse() as response:
                    self.assertEqual(expected, response.status)
                    response.read()
            connect.assert_not_called()
            upstream = io.BytesIO(ProviderTest.events({"type": "response.completed"}))
            upstream.status = 200
            upstream.headers = Message()
            upstream.headers["Content-Type"] = "text/event-stream"
            connect.return_value.getresponse.return_value = upstream
            self.connection.request("POST", "/work/bifrost/session", '{"prompt":"test"}',
                                    {**headers, "X-Sylph-Work-Token": token})
            with self.connection.getresponse() as response:
                self.assertEqual({"type": "done"}, json.loads(response.read()))
            connect.assert_called_once_with("gateway.example", timeout=20)
            self.assertEqual("/team/openai/v1/responses", connect.return_value.request.call_args.args[1])

    def test_bifrost_session_url_cannot_override_a_fixed_gateway(self):
        provider = bifrost_provider("https://fixed.example/openai/v1/responses")
        self.server.RequestHandlerClass = BACKEND["handler_for"](provider, provider_name="bifrost")
        headers = {"Content-Type": "application/json", "Authorization": "Bearer fixture-key",
                   "X-Sylph-Model": "fixture-model", "X-Sylph-Bifrost-Base-URL": "https://other.example/openai/v1"}
        with patch("work_mode_provider_stream.http.client.HTTPSConnection") as connect:
            self.connection.request("POST", "/work/bifrost/session", '{"prompt":"test"}', headers)
            with self.connection.getresponse() as response:
                self.assertEqual(409, response.status)
                response.read()
            connect.assert_not_called()

    def test_bifrost_route_uses_operator_endpoint_and_supports_model_aliases(self):
        endpoint = "https://gateway.example/company/responses"
        self.server.RequestHandlerClass = BACKEND["handler_for"](
            bifrost_provider(endpoint), provider_name="bifrost", effort_models={"high": "fabric/team/large"})
        headers = {
            "Content-Type": "application/json",
            "Authorization": "Bearer fixture-key",
            "X-Sylph-Model": "fabric/team/default",
        }
        body = {"prompt": "Example", "endpoint": "https://other.example/responses"}
        stream = ProviderTest.events(
            {"type": "response.output_text.delta", "delta": '{"code":"int x = 1;"}\n'},
            {"type": "response.completed"},
        )

        def mock_response():
            response = io.BytesIO(stream)
            response.status = 200
            response.headers = Message()
            response.headers["Content-Type"] = "text/event-stream"
            return response

        with patch("work_mode_provider_stream.http.client.HTTPSConnection") as connect:
            connect.return_value.getresponse.side_effect = mock_response
            self.connection.request("POST", "/work/openai", json.dumps(body), headers)
            with self.connection.getresponse() as response:
                self.assertEqual(404, response.status)
                response.read()
            self.connection.request("POST", "/work/bifrost", json.dumps(body),
                                    {**headers, "X-Sylph-Model": "fabric//default"})
            with self.connection.getresponse() as response:
                self.assertEqual(400, response.status)
                response.read()
            connect.assert_not_called()

            for effort, model in (("medium", "fabric/team/default"), ("high", "fabric/team/large")):
                self.connection.request("POST", "/work/bifrost", json.dumps({**body, "effort": effort}), headers)
                with self.connection.getresponse() as response:
                    self.assertEqual(200, response.status)
                    line, done = map(json.loads, response.read().splitlines())
                    self.assertEqual("int x = 1;", line["code"])
                    self.assertEqual({"type": "done"}, done)
                method, path, payload, upstream_headers = connect.return_value.request.call_args.args
                self.assertEqual(("POST", "/company/responses"), (method, path))
                self.assertEqual(model, json.loads(payload)["model"])
                self.assertEqual("Bearer fixture-key", upstream_headers["Authorization"])
            self.assertEqual(2, connect.call_count)
            for call in connect.call_args_list:
                self.assertEqual(("gateway.example",), call.args)


    def test_bifrost_maps_upstream_status_without_exposing_the_gateway_body(self):
        provider = bifrost_provider("https://gateway.example/responses")
        self.server.RequestHandlerClass = BACKEND["handler_for"](provider, provider_name="bifrost")
        headers = {"Content-Type": "application/json", "Authorization": "Bearer fixture-key",
                   "X-Sylph-Model": "fabric/model"}
        for status, error in ((401, "invalid_key"), (403, "access_denied"), (429, "usage_limit"), (502, None)):
            with self.subTest(status=status), patch("work_mode_provider_stream.http.client.HTTPSConnection") as connect:
                upstream = io.BytesIO(b"Internal gateway details and fixture-key")
                upstream.status = status
                connect.return_value.getresponse.return_value = upstream
                self.connection.request("POST", "/work/bifrost", '{"prompt":"sample"}', headers)
                with self.connection.getresponse() as response:
                    self.assertEqual(200, response.status)
                    events = [json.loads(line) for line in response.read().splitlines()]
                    self.assertEqual([{"type": "error", "error": error}] if error else [], events)
                connect.return_value.close.assert_called_once()

    def test_bifrost_reports_only_the_gateway_host_to_local_clients(self):
        token = "fixture-access-token-for-work-mode"
        provider = bifrost_provider("https://gateway.example:8443/private/responses")
        self.server.RequestHandlerClass = BACKEND["handler_for"](
            provider, provider_name="bifrost", access_token=token, gateway_host=provider.host)
        for extra, status in (({"Origin": "https://other.example"}, 403),
                              ({"Host": "other.example"}, 403),
                              ({"X-Sylph-Work-Token": "wrong"}, 401), ({}, 204)):
            headers = {"X-Sylph-Work-Token": token, **extra}
            with self.subTest(status=status), patch("work_mode_provider_stream.http.client.HTTPSConnection") as upstream:
                self.connection.request("GET", "/work/bifrost", headers=headers)
                with self.connection.getresponse() as response:
                    self.assertEqual(status, response.status)
                    self.assertEqual("gateway.example:8443" if status == 204 else None,
                                     response.getheader("X-Sylph-Bifrost-Host"))
                    self.assertNotIn(b"/private/responses", response.read())
                upstream.assert_not_called()


class ProviderTest(unittest.TestCase):
    @staticmethod
    def events(*events):
        return "".join(f"data: {json.dumps(event)}\r\n\r\n" for event in events).encode()

    @staticmethod
    def text(delta):
        return {"type": "content_block_delta", "delta": {"type": "text_delta", "text": delta}}

    def mock_connection(self, connect, payload):
        response = io.BytesIO(payload)
        response.status = 200
        response.headers = Message()
        response.headers["Content-Type"] = "text/event-stream"
        connection = connect.return_value
        connection.getresponse.return_value = response
        return connection

    def test_requests_the_configured_model_and_reassembles_split_lines(self):
        payload = self.events(
            self.text('{"code":"int x'),
            self.text(' = 1;","explanation":"Set x."}\n{"code":"","explanation":"Hi there!"}'),
            {"type": "ping"},
            {"type": "message_delta", "delta": {"stop_reason": "end_turn"}},
            {"type": "message_stop"},
        )
        with patch("work_mode_provider_stream.http.client.HTTPSConnection") as connect:
            connection = self.mock_connection(connect, payload)
            lines = claude_provider("Write Java", api_key="fixture-key", model="fixture-model")
            self.assertEqual(("int x = 1;", "Set x."), next(lines))
            method, path, body, headers = connection.request.call_args.args
            self.assertEqual(("POST", "/v1/messages"), (method, path))
            self.assertEqual("fixture-key", headers["x-api-key"])
            request = json.loads(body)
            self.assertTrue(request["stream"])
            self.assertEqual("fixture-model", request["model"])
            self.assertEqual([{"role": "user", "content": "Write Java"}], request["messages"])
            self.assertEqual([("// Select this line to read the reply", "Hi there!")], list(lines))
            connection.close.assert_called_once()

    def test_rejects_malformed_or_unfinished_streams(self):
        cases = [
            self.events(self.text("not json\n")),
            self.events({"type": "error"}),
            self.events(self.text('{"code":"x"}')),
            self.events({"type": "message_delta", "delta": {"stop_reason": "max_tokens"}},
                        {"type": "message_stop"}),
        ]
        for payload in cases:
            with self.subTest(payload=payload), self.assertRaises(ValueError):
                list(decode_lines(claude_text(read_events(io.BytesIO(payload)))))

    def test_openai_reassembles_deltas_and_uses_backend_credentials(self):
        payload = self.events(
            {"type": "response.output_text.delta", "delta": '{"code":"int'},
            {"type": "response.output_text.delta", "delta": ' x = 1;"}\n{"code":"x++;","explanation":"Add one."}'},
            {"type": "response.completed"},
        )
        with patch("work_mode_provider_stream.http.client.HTTPSConnection") as connect:
            connection = self.mock_connection(connect, payload)
            self.assertEqual([("int x = 1;", None), ("x++;", "Add one.")],
                             list(openai_provider("Write Java", api_key="fixture-key", model="fixture-model")))
            connect.assert_called_once_with("api.openai.com", timeout=20)
            method, path, body, headers = connection.request.call_args.args
            self.assertEqual(("POST", "/v1/responses"), (method, path))
            self.assertEqual("Bearer fixture-key", headers["Authorization"])
            request = json.loads(body)
            self.assertEqual(("fixture-model", "Write Java", True, False),
                             (request["model"], request["input"], request["stream"], request["store"]))
            connection.close.assert_called_once()

    def test_bifrost_streams_from_the_configured_gateway_and_closes_on_cancel(self):
        provider = bifrost_provider("https://gateway.example:8443/company/openai/responses")
        payload = self.events(
            {"type": "response.output_text.delta", "delta": '{"code":"int'},
            {"type": "response.output_text.delta", "delta": ' x = 1;","explanation":"Set x."}\n'},
            {"type": "response.completed"},
        )
        with patch("work_mode_provider_stream.http.client.HTTPSConnection") as connect:
            connection = self.mock_connection(connect, payload)
            self.assertEqual([("int x = 1;", "Set x.")],
                             list(provider("Sample prompt", api_key="fixture-key", model="fabric/coding-model")))
            connect.assert_called_once_with("gateway.example:8443", timeout=20)
            method, path, body, headers = connection.request.call_args.args
            self.assertEqual(("POST", "/company/openai/responses"), (method, path))
            self.assertEqual("Bearer fixture-key", headers["Authorization"])
            self.assertEqual("fabric/coding-model", json.loads(body)["model"])
            connection.close.assert_called_once()

            connection.reset_mock()
            self.mock_connection(connect, payload)
            lines = provider("Sample prompt", api_key="fixture-key", model="fabric/coding-model")
            next(lines)
            lines.close()
            connection.close.assert_called_once()

    def test_bifrost_rejects_invalid_endpoints_before_connecting(self):
        for endpoint in (
            None, "http://gateway.example/responses", "https://gateway.example/",
            "https://user:secret@gateway.example/responses", "https://gateway.example/responses?key=secret",
            "https://gateway.example/responses#fragment", "https://gateway.example:70000/responses",
            "https://gateway.example//other.example/responses", "https://gateway.example/\nresponses",
        ):
            with self.subTest(endpoint=endpoint), self.assertRaisesRegex(ValueError, "full HTTPS Responses URL"):
                bifrost_provider(endpoint)

    def test_bifrost_closes_on_rejection_without_redirect_or_fallback(self):
        provider = bifrost_provider("https://gateway.example/responses")
        for status in (307, 401, 403, 429):
            with self.subTest(status=status), patch("work_mode_provider_stream.http.client.HTTPSConnection") as connect:
                connection = self.mock_connection(connect, b"")
                response = connection.getresponse.return_value
                response.status = status
                response.headers["Location"] = "https://other.example/responses"
                with self.assertRaisesRegex(ValueError, "did not return a message stream"):
                    list(provider("Sample prompt", api_key="fixture-key", model="coding-model"))
                connect.assert_called_once_with("gateway.example", timeout=20)
                connection.request.assert_called_once()
                connection.close.assert_called_once()

    def test_gemini_uses_candidate_text_and_skips_thought_parts(self):
        payload = self.events(
            {"candidates": [{"content": {"parts": [{"text": "private thought", "thought": True},
                                                   {"text": '{"code":"int x'}]}}]},
            {"candidates": [{"content": {"parts": [{"text": ' = 1;","explanation":"Set x."}'}]},
                             "finishReason": "STOP"}]},
        )
        with patch("work_mode_provider_stream.http.client.HTTPSConnection") as connect:
            connection = self.mock_connection(connect, payload)
            self.assertEqual([("int x = 1;", "Set x.")],
                             list(gemini_provider("Write Java", api_key="fixture-key", model="models/fixture-model")))
            connect.assert_called_once_with("generativelanguage.googleapis.com", timeout=20)
            method, path, body, headers = connection.request.call_args.args
            self.assertEqual(("POST", "/v1beta/models/fixture-model:streamGenerateContent?alt=sse"), (method, path))
            self.assertEqual("fixture-key", headers["x-goog-api-key"])
            self.assertEqual([{"role": "user", "parts": [{"text": "Write Java"}]}], json.loads(body)["contents"])
            connection.close.assert_called_once()

    def test_openai_and_gemini_reject_interrupted_or_blocked_streams(self):
        for consume, events in [
            (openai_text, [{"type": "response.incomplete"}]),
            (openai_text, [{"type": "response.refusal.done"}]),
            (openai_text, [{"type": "response.output_text.delta", "delta": '{"code":"x;"}'}]),
            (gemini_text, [{"promptFeedback": {"blockReason": "SAFETY"}}]),
            (gemini_text, [{"candidates": [{"finishReason": "MAX_TOKENS"}]}]),
            (gemini_text, [{"candidates": [{"content": {"parts": [{"text": '{"code":"x;"}'}]}}]}]),
        ]:
            with self.subTest(events=events), self.assertRaises(ValueError):
                list(decode_lines(consume(events)))


if __name__ == "__main__":
    unittest.main()
