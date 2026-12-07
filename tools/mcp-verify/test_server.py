#!/usr/bin/env python3
"""End-to-end stdio JSON-RPC 2.0 tests for tools/mcp-verify/server.py."""

from __future__ import annotations

import json
import subprocess
import sys
import unittest
from pathlib import Path

SERVER_PATH = Path(__file__).resolve().parent / "server.py"


class McpVerifyServerTest(unittest.TestCase):
    def _rpc(self, requests: list[dict]) -> list[dict]:
        payload = "\n".join(json.dumps(r) for r in requests) + "\n"
        proc = subprocess.run(
            [sys.executable, str(SERVER_PATH)],
            input=payload,
            capture_output=True,
            text=True,
            timeout=120,
            check=False,
        )
        self.assertEqual(proc.returncode, 0, msg=f"stderr: {proc.stderr}")
        lines = [line for line in proc.stdout.splitlines() if line.strip()]
        return [json.loads(line) for line in lines]

    def test_initialize_and_list_tools(self) -> None:
        responses = self._rpc(
            [
                {
                    "jsonrpc": "2.0",
                    "id": 1,
                    "method": "initialize",
                    "params": {"protocolVersion": "2024-11-05"},
                },
                {"jsonrpc": "2.0", "method": "notifications/initialized"},
                {"jsonrpc": "2.0", "id": 2, "method": "tools/list", "params": {}},
            ]
        )
        self.assertEqual(len(responses), 2)
        self.assertEqual(responses[0]["result"]["serverInfo"]["name"], "yuji-verify")
        tool_names = {t["name"] for t in responses[1]["result"]["tools"]}
        self.assertEqual(
            tool_names,
            {"run_verify", "start_verify", "poll_verify", "cancel_verify", "check_env", "list_targets"},
        )

    def test_check_env_and_verify_split(self) -> None:
        responses = self._rpc(
            [
                {
                    "jsonrpc": "2.0",
                    "id": 10,
                    "method": "tools/call",
                    "params": {"name": "check_env", "arguments": {}},
                },
                {
                    "jsonrpc": "2.0",
                    "id": 11,
                    "method": "tools/call",
                    "params": {"name": "run_verify", "arguments": {"target": "verify_split"}},
                },
            ]
        )
        self.assertEqual(len(responses), 2)
        env_res = responses[0]["result"]
        self.assertFalse(env_res["isError"])
        env_data = json.loads(env_res["content"][0]["text"])
        self.assertTrue(env_data["repo_exists"])
        self.assertTrue(env_data["java_home"])

        split_res = responses[1]["result"]
        self.assertFalse(split_res["isError"], msg=split_res["content"][0]["text"])
        self.assertIn("GATE PASS", split_res["content"][0]["text"])

    def test_async_start_and_poll_verify(self) -> None:
        proc = subprocess.Popen(
            [sys.executable, str(SERVER_PATH)],
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
        )
        assert proc.stdin is not None and proc.stdout is not None

        def send(req: dict) -> dict:
            proc.stdin.write(json.dumps(req) + "\n")
            proc.stdin.flush()
            line = proc.stdout.readline()
            return json.loads(line)

        try:
            start_resp = send(
                {
                    "jsonrpc": "2.0",
                    "id": 30,
                    "method": "tools/call",
                    "params": {"name": "start_verify", "arguments": {"target": "i18n_and_packs"}},
                }
            )
            self.assertFalse(start_resp["result"]["isError"])
            start_data = json.loads(start_resp["result"]["content"][0]["text"])
            job_id = start_data["job_id"]
            self.assertEqual(start_data["status"], "running")

            poll_resp = send(
                {
                    "jsonrpc": "2.0",
                    "id": 31,
                    "method": "tools/call",
                    "params": {"name": "poll_verify", "arguments": {"job_id": job_id, "wait_seconds": 15}},
                }
            )
            self.assertFalse(poll_resp["result"]["isError"], msg=poll_resp["result"]["content"][0]["text"])
            poll_data = json.loads(poll_resp["result"]["content"][0]["text"])
            self.assertEqual(poll_data["status"], "passed")
            self.assertEqual(poll_data["exit_code"], 0)
            self.assertIn("strings_en.json", poll_data["output"])
        finally:
            proc.stdin.close()
            proc.wait(timeout=10)

    def test_rejects_unknown_target_and_bad_filter(self) -> None:
        responses = self._rpc(
            [
                {
                    "jsonrpc": "2.0",
                    "id": 20,
                    "method": "tools/call",
                    "params": {"name": "run_verify", "arguments": {"target": "rm_rf"}},
                },
                {
                    "jsonrpc": "2.0",
                    "id": 21,
                    "method": "tools/call",
                    "params": {
                        "name": "run_verify",
                        "arguments": {"target": "jvm_test", "test_filter": "Foo;whoami"},
                    },
                },
                {
                    "jsonrpc": "2.0",
                    "id": 22,
                    "method": "tools/call",
                    "params": {"name": "poll_verify", "arguments": {"job_id": "nonexistent"}},
                },
            ]
        )
        self.assertTrue(responses[0]["result"]["isError"])
        self.assertTrue(responses[1]["result"]["isError"])
        self.assertTrue(responses[2]["result"]["isError"])


if __name__ == "__main__":
    unittest.main()
