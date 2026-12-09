#!/usr/bin/env python3
"""Zero-dependency stdio MCP server for whitelisted build/test verification in yuji.

Exposes only predefined build, test, and gate targets (no arbitrary shell execution),
and automatically enriches PATH / JAVA_HOME / ANDROID_HOME for macOS GUI MCP hosts.
Supports both synchronous (`run_verify`) and asynchronous (`start_verify` / `poll_verify` /
`cancel_verify`) execution so long-running Gradle tasks never hit MCP client timeouts.
"""

from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
import sys
import threading
import time
import uuid
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

SERVER_NAME = "yuji-verify"
SERVER_VERSION = "0.2.0"
DEFAULT_PROTOCOL_VERSION = "2024-11-05"
MAX_OUTPUT_CHARS = 16_000
HEAD_CHARS = 2_000
TAIL_CHARS = MAX_OUTPUT_CHARS - HEAD_CHARS - 120
MAX_POLL_WAIT_SECONDS = 18.0
TEST_FILTER_RE = re.compile(r"^[A-Za-z0-9_.*$-]+$")

REPO_ROOT = Path(os.environ.get("YUJI_REPO_ROOT") or Path(__file__).resolve().parents[2])


@dataclass
class VerifyJob:
    job_id: str
    target: str
    commands: list[list[str]]
    timeout: float
    started_at: float = field(default_factory=time.monotonic)
    finished_at: float | None = None
    status: str = "running"  # running | passed | failed | timeout | cancelled | error
    exit_code: int | None = None
    current_command: str = ""
    chunks: list[str] = field(default_factory=list)
    active_proc: subprocess.Popen[str] | None = None
    done_event: threading.Event = field(default_factory=threading.Event)
    cancel_requested: bool = False


_JOBS_LOCK = threading.Lock()
_JOBS: dict[str, VerifyJob] = {}


def _detect_java_home(env: dict[str, str]) -> str | None:
    existing = env.get("JAVA_HOME")
    if existing and (Path(existing) / "bin" / "java").exists():
        return existing

    # Try macOS java_home utility first (respects user-installed JDKs)
    if Path("/usr/libexec/java_home").exists():
        for version in ("17", "21", ""):
            cmd = ["/usr/libexec/java_home"] + (["-v", version] if version else [])
            try:
                proc = subprocess.run(
                    cmd, capture_output=True, text=True, timeout=5, check=False
                )
                candidate = proc.stdout.strip()
                if proc.returncode == 0 and candidate and (Path(candidate) / "bin" / "java").exists():
                    return candidate
            except OSError:
                pass

    candidates = [
        Path("/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home"),
        Path("/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home"),
        Path("/opt/homebrew/opt/openjdk/libexec/openjdk.jdk/Contents/Home"),
        Path("/Applications/Android Studio.app/Contents/jbr/Contents/Home"),
    ]
    for path in candidates:
        if (path / "bin" / "java").exists():
            return str(path)
    return None


def _detect_python(env: dict[str, str]) -> str:
    override = env.get("YUJI_PYTHON")
    if override and Path(override).exists():
        return override

    venv_py = REPO_ROOT / ".venv" / "bin" / "python3"
    if venv_py.exists():
        return str(venv_py)

    for candidate in (sys.executable, "/opt/homebrew/bin/python3", "/usr/local/bin/python3"):
        if candidate and Path(candidate).exists():
            return candidate
    return shutil.which("python3", path=env.get("PATH")) or "python3"


def build_runtime_env() -> dict[str, str]:
    env = dict(os.environ)

    path_parts = [p for p in env.get("PATH", "").split(os.pathsep) if p]
    for extra in ("/opt/homebrew/bin", "/opt/homebrew/sbin", "/usr/local/bin"):
        if Path(extra).is_dir() and extra not in path_parts:
            path_parts.insert(0, extra)

    java_home = _detect_java_home(env)
    if java_home:
        env["JAVA_HOME"] = java_home
        java_bin = str(Path(java_home) / "bin")
        if java_bin not in path_parts:
            path_parts.insert(0, java_bin)

    if not env.get("ANDROID_HOME"):
        android_sdk = Path.home() / "Library" / "Android" / "sdk"
        if android_sdk.is_dir():
            env["ANDROID_HOME"] = str(android_sdk)
            env.setdefault("ANDROID_SDK_ROOT", str(android_sdk))

    env["PATH"] = os.pathsep.join(path_parts)
    return env


def _truncate_output(text: str) -> str:
    if len(text) <= MAX_OUTPUT_CHARS:
        return text
    omitted = len(text) - HEAD_CHARS - TAIL_CHARS
    return (
        f"{text[:HEAD_CHARS]}\n\n"
        f"... [truncated {omitted} chars; showing head and tail] ...\n\n"
        f"{text[-TAIL_CHARS:]}"
    )


def _targets(python_bin: str) -> dict[str, dict[str, Any]]:
    return {
        "jvm_test": {
            "description": "Run Kotlin/JVM engine unit tests (:composeApp:jvmTest). Supports optional test_filter.",
            "timeout": 600,
            "commands": [["./gradlew", ":composeApp:jvmTest", "--console=plain"]],
            "supports_test_filter": True,
        },
        "android_debug": {
            "description": "Build Android debug APK (:androidApp:assembleDebug).",
            "timeout": 900,
            "commands": [["./gradlew", ":androidApp:assembleDebug", "--console=plain"]],
        },
        "ios_framework": {
            "description": "Link iOS Simulator arm64 Kotlin framework (:composeApp:linkDebugFrameworkIosSimulatorArm64).",
            "timeout": 900,
            "commands": [
                ["./gradlew", ":composeApp:linkDebugFrameworkIosSimulatorArm64", "--console=plain"]
            ],
        },
        "check_all": {
            "description": "Run the full local gate script (bash scripts/check.sh).",
            "timeout": 1200,
            "commands": [["bash", "scripts/check.sh"]],
        },
        "python_tests": {
            "description": "Run Python unit tests under tools/ingest/tests.",
            "timeout": 120,
            "commands": [[python_bin, "-m", "unittest", "discover", "-s", "tools/ingest/tests", "-q"]],
        },
        "i18n_and_packs": {
            "description": "Run all i18n and expansion-pack verification gates from scripts/check.sh.",
            "timeout": 180,
            "commands": [
                [python_bin, "tools/build-data/extract_strings.py", "--self-test"],
                [python_bin, "tools/build-data/extract_strings.py", "--check"],
                [python_bin, "tools/build-data/build_english_strings.py", "--check"],
                [python_bin, "tools/build-data/verify_packs.py", "--self-test"],
                [python_bin, "tools/build-data/verify_packs.py"],
                [python_bin, "tools/build-data/build_packs.py", "--self-test"],
                [python_bin, "tools/build-data/build_tang_shi_pack.py", "--check"],
                [python_bin, "tools/build-data/build_tang_dao_pack.py", "--check"],
                [python_bin, "tools/build-data/test_pack_pipeline.py"],
                [python_bin, "tools/build-data/fill_event_sources.py", "--self-test"],
                [python_bin, "tools/build-data/fill_event_stories.py", "--self-test"],
                [python_bin, "tools/build-data/fill_event_stories_en.py", "--self-test"],
                [python_bin, "tools/build-data/fill_arc_english.py", "--self-test"],
                [python_bin, "tools/build-data/fill_themes.py", "--self-test"],
                [python_bin, "tools/build-data/fill_cities.py", "--self-test"],
                [python_bin, "tools/build-data/fill_polities.py", "--self-test"],
                [python_bin, "tools/build-data/fill_journeys.py", "--self-test"],
            ],
        },
        "verify_split": {
            "description": "Verify base snapshot/layer split files against baseline (tools/build-data/verify_split.py).",
            "timeout": 120,
            "commands": [[python_bin, "tools/build-data/verify_split.py"]],
        },
        "check_equivalence": {
            "description": "Run data ingest equivalence self-test (tools/ingest/check_equivalence.py --self-test).",
            "timeout": 120,
            "commands": [[python_bin, "tools/ingest/check_equivalence.py", "--self-test"]],
        },
        "verify_bundle": {
            "description": "Verify assembled atlas bundle (tools/build-data/verify_bundle.py).",
            "timeout": 120,
            "commands": [
                [
                    python_bin,
                    "tools/build-data/verify_bundle.py",
                    "--raw",
                    "data/raw",
                    "--gz",
                    "composeApp/src/commonMain/composeResources/files/atlas/atlas.json.gz",
                ]
            ],
        },
        "test_gate": {
            "description": "Run data test gate (tools/build-data/test_gate.py).",
            "timeout": 120,
            "commands": [[python_bin, "tools/build-data/test_gate.py"]],
        },
    }


def _resolve_plan(
    args: dict[str, Any],
) -> tuple[tuple[str, list[list[str]], float, dict[str, str]] | None, dict[str, Any] | None]:
    target = args.get("target")
    if not isinstance(target, str):
        return None, {
            "content": [{"type": "text", "text": "Error: 'target' must be a string."}],
            "isError": True,
        }

    env = build_runtime_env()
    python_bin = _detect_python(env)
    targets = _targets(python_bin)

    if target not in targets:
        allowed = ", ".join(sorted(targets))
        return None, {
            "content": [
                {"type": "text", "text": f"Error: unknown target '{target}'. Allowed: {allowed}"}
            ],
            "isError": True,
        }

    spec = targets[target]
    commands = [list(c) for c in spec["commands"]]

    test_filter = args.get("test_filter")
    if test_filter:
        if not spec.get("supports_test_filter"):
            return None, {
                "content": [
                    {"type": "text", "text": f"Error: target '{target}' does not support test_filter."}
                ],
                "isError": True,
            }
        if not isinstance(test_filter, str) or not TEST_FILTER_RE.match(test_filter):
            return None, {
                "content": [
                    {
                        "type": "text",
                        "text": "Error: test_filter contains disallowed characters (only A-Z, a-z, 0-9, _, ., *, $, -).",
                    }
                ],
                "isError": True,
            }
        commands[0].extend(["--tests", test_filter])

    if args.get("offline") and commands[0][0] == "./gradlew":
        commands[0].append("--offline")

    timeout = args.get("timeout_seconds", spec["timeout"])
    if not isinstance(timeout, (int, float)) or timeout <= 0 or timeout > 1800:
        timeout = spec["timeout"]

    return (target, commands, float(timeout), env), None


def handle_check_env() -> dict[str, Any]:
    env = build_runtime_env()
    python_bin = _detect_python(env)

    java_version = "not found"
    java_bin = shutil.which("java", path=env["PATH"])
    if java_bin:
        try:
            proc = subprocess.run(
                [java_bin, "-version"],
                capture_output=True,
                text=True,
                env=env,
                timeout=10,
                check=False,
            )
            first_line = (proc.stderr or proc.stdout).strip().splitlines()[:1]
            java_version = first_line[0] if first_line else f"exit {proc.returncode}"
        except OSError as exc:
            java_version = f"error: {exc}"

    py_yaml = False
    try:
        proc = subprocess.run(
            [python_bin, "-c", "import yaml; print(yaml.__version__)"],
            capture_output=True,
            text=True,
            env=env,
            timeout=10,
            check=False,
        )
        py_yaml = proc.returncode == 0
    except OSError:
        py_yaml = False

    atlas_bundle = REPO_ROOT / "composeApp/src/commonMain/composeResources/files/atlas/atlas.json.gz"
    info = {
        "repo_root": str(REPO_ROOT),
        "repo_exists": REPO_ROOT.is_dir(),
        "java_home": env.get("JAVA_HOME"),
        "java_version": java_version,
        "python": python_bin,
        "pyyaml_installed": py_yaml,
        "android_home": env.get("ANDROID_HOME"),
        "xcodebuild": shutil.which("xcodebuild", path=env["PATH"]),
        "gradle_user_home": env.get("GRADLE_USER_HOME") or str(Path.home() / ".gradle"),
        "atlas_bundle_present": atlas_bundle.exists(),
    }
    return {
        "content": [{"type": "text", "text": json.dumps(info, ensure_ascii=False, indent=2)}],
        "isError": False,
    }


def handle_list_targets() -> dict[str, Any]:
    env = build_runtime_env()
    python_bin = _detect_python(env)
    targets = _targets(python_bin)
    lines = []
    for name, spec in targets.items():
        cmds = " && ".join(" ".join(c) for c in spec["commands"])
        lines.append(f"- {name}: {spec['description']}\n  cmd: {cmds}")
    return {
        "content": [{"type": "text", "text": "\n".join(lines)}],
        "isError": False,
    }


def handle_run_verify(args: dict[str, Any]) -> dict[str, Any]:
    plan, err = _resolve_plan(args)
    if err is not None or plan is None:
        return err or {"content": [{"type": "text", "text": "Error: invalid plan"}], "isError": True}
    target, commands, timeout, env = plan

    start = time.monotonic()
    chunks: list[str] = []
    final_code = 0

    for cmd in commands:
        cmd_str = " ".join(cmd)
        try:
            proc = subprocess.run(
                cmd,
                cwd=str(REPO_ROOT),
                env=env,
                capture_output=True,
                text=True,
                timeout=timeout,
                check=False,
            )
        except subprocess.TimeoutExpired as exc:
            elapsed = time.monotonic() - start
            partial = (exc.stdout or "") + ("\n" + exc.stderr if exc.stderr else "")
            msg = (
                f"TARGET: {target}\n"
                f"STATUS: TIMEOUT after {elapsed:.1f}s\n"
                f"COMMAND: {cmd_str}\n\n"
                f"{_truncate_output(partial)}"
            )
            return {"content": [{"type": "text", "text": msg}], "isError": True}
        except OSError as exc:
            msg = f"TARGET: {target}\nSTATUS: FAILED TO START\nCOMMAND: {cmd_str}\nERROR: {exc}"
            return {"content": [{"type": "text", "text": msg}], "isError": True}

        combined = ""
        if proc.stdout:
            combined += proc.stdout
        if proc.stderr:
            if combined and not combined.endswith("\n"):
                combined += "\n"
            combined += proc.stderr

        chunks.append(f"$ {cmd_str}\n[exit={proc.returncode}]\n{combined.strip()}")
        if proc.returncode != 0:
            final_code = proc.returncode
            break

    elapsed = time.monotonic() - start
    status = "PASS" if final_code == 0 else f"FAIL (exit {final_code})"
    body = _truncate_output("\n\n".join(chunks))
    report = f"TARGET: {target}\nSTATUS: {status}\nDURATION: {elapsed:.2f}s\n\n{body}"
    return {
        "content": [{"type": "text", "text": report}],
        "isError": final_code != 0,
    }


def _run_job_worker(job: VerifyJob, env: dict[str, str]) -> None:
    try:
        for cmd in job.commands:
            with _JOBS_LOCK:
                if job.cancel_requested:
                    job.status = "cancelled"
                    return
                cmd_str = " ".join(cmd)
                job.current_command = cmd_str

            remaining = job.timeout - (time.monotonic() - job.started_at)
            if remaining <= 0:
                with _JOBS_LOCK:
                    job.status = "timeout"
                    job.chunks.append(f"$ {cmd_str}\n[timeout before start]")
                return

            try:
                proc = subprocess.Popen(
                    cmd,
                    cwd=str(REPO_ROOT),
                    env=env,
                    stdout=subprocess.PIPE,
                    stderr=subprocess.STDOUT,
                    text=True,
                )
            except OSError as exc:
                with _JOBS_LOCK:
                    job.status = "error"
                    job.chunks.append(f"$ {cmd_str}\n[failed to start: {exc}]")
                return

            with _JOBS_LOCK:
                job.active_proc = proc

            try:
                out, _ = proc.communicate(timeout=remaining)
            except subprocess.TimeoutExpired:
                proc.kill()
                out, _ = proc.communicate()
                with _JOBS_LOCK:
                    job.active_proc = None
                    job.status = "timeout"
                    job.chunks.append(f"$ {cmd_str}\n[timeout]\n{(out or '').strip()}")
                return

            with _JOBS_LOCK:
                job.active_proc = None
                job.chunks.append(f"$ {cmd_str}\n[exit={proc.returncode}]\n{(out or '').strip()}")
                if job.cancel_requested:
                    job.status = "cancelled"
                    job.exit_code = proc.returncode
                    return
                if proc.returncode != 0:
                    job.status = "failed"
                    job.exit_code = proc.returncode
                    return

        with _JOBS_LOCK:
            job.status = "passed"
            job.exit_code = 0
    finally:
        with _JOBS_LOCK:
            job.finished_at = time.monotonic()
            job.active_proc = None
        job.done_event.set()


def handle_start_verify(args: dict[str, Any]) -> dict[str, Any]:
    plan, err = _resolve_plan(args)
    if err is not None or plan is None:
        return err or {"content": [{"type": "text", "text": "Error: invalid plan"}], "isError": True}
    target, commands, timeout, env = plan

    job_id = uuid.uuid4().hex[:10]
    job = VerifyJob(job_id=job_id, target=target, commands=commands, timeout=timeout)
    with _JOBS_LOCK:
        _JOBS[job_id] = job

    worker = threading.Thread(target=_run_job_worker, args=(job, env), daemon=True)
    worker.start()

    payload = {
        "job_id": job_id,
        "target": target,
        "status": "running",
        "commands": [" ".join(c) for c in commands],
    }
    return {
        "content": [{"type": "text", "text": json.dumps(payload, ensure_ascii=False, indent=2)}],
        "isError": False,
    }


def handle_poll_verify(args: dict[str, Any]) -> dict[str, Any]:
    job_id = args.get("job_id")
    if not isinstance(job_id, str) or not job_id:
        return {
            "content": [{"type": "text", "text": "Error: 'job_id' must be a non-empty string."}],
            "isError": True,
        }

    with _JOBS_LOCK:
        job = _JOBS.get(job_id)
    if job is None:
        return {
            "content": [{"type": "text", "text": f"Error: unknown job_id '{job_id}'."}],
            "isError": True,
        }

    wait_seconds = args.get("wait_seconds", 0)
    if isinstance(wait_seconds, (int, float)) and wait_seconds > 0:
        job.done_event.wait(timeout=min(float(wait_seconds), MAX_POLL_WAIT_SECONDS))

    with _JOBS_LOCK:
        end_t = job.finished_at if job.finished_at is not None else time.monotonic()
        elapsed = round(end_t - job.started_at, 2)
        output = _truncate_output("\n\n".join(job.chunks))
        payload = {
            "job_id": job.job_id,
            "target": job.target,
            "status": job.status,
            "exit_code": job.exit_code,
            "elapsed_seconds": elapsed,
            "current_command": job.current_command,
            "output": output,
        }
        is_err = job.status in ("failed", "timeout", "error")

    return {
        "content": [{"type": "text", "text": json.dumps(payload, ensure_ascii=False, indent=2)}],
        "isError": is_err,
    }


def handle_cancel_verify(args: dict[str, Any]) -> dict[str, Any]:
    job_id = args.get("job_id")
    if not isinstance(job_id, str) or not job_id:
        return {
            "content": [{"type": "text", "text": "Error: 'job_id' must be a non-empty string."}],
            "isError": True,
        }

    with _JOBS_LOCK:
        job = _JOBS.get(job_id)
        if job is None:
            return {
                "content": [{"type": "text", "text": f"Error: unknown job_id '{job_id}'."}],
                "isError": True,
            }
        job.cancel_requested = True
        proc = job.active_proc

    if proc is not None and proc.poll() is None:
        proc.terminate()
    job.done_event.wait(timeout=3.0)

    with _JOBS_LOCK:
        payload = {"job_id": job.job_id, "target": job.target, "status": job.status}
    return {
        "content": [{"type": "text", "text": json.dumps(payload, ensure_ascii=False, indent=2)}],
        "isError": False,
    }


TARGET_ENUM = [
    "jvm_test",
    "android_debug",
    "ios_framework",
    "check_all",
    "python_tests",
    "i18n_and_packs",
    "verify_split",
    "check_equivalence",
    "verify_bundle",
    "test_gate",
]

RUN_TARGET_PROPS = {
    "target": {
        "type": "string",
        "enum": TARGET_ENUM,
        "description": "Whitelisted verification target to run.",
    },
    "test_filter": {
        "type": "string",
        "description": "Optional Gradle --tests filter (only for target='jvm_test').",
    },
    "offline": {
        "type": "boolean",
        "description": "Pass --offline to Gradle targets.",
    },
    "timeout_seconds": {
        "type": "integer",
        "description": "Optional timeout override in seconds (max 1800).",
    },
}

TOOLS_SCHEMA = [
    {
        "name": "run_verify",
        "description": (
            "Run a whitelisted build, test, or data-gate verification command synchronously."
        ),
        "inputSchema": {
            "type": "object",
            "properties": RUN_TARGET_PROPS,
            "required": ["target"],
        },
    },
    {
        "name": "start_verify",
        "description": (
            "Start a whitelisted verification target asynchronously and return a job_id immediately "
            "(recommended for long-running Gradle tasks such as jvm_test, android_debug, check_all)."
        ),
        "inputSchema": {
            "type": "object",
            "properties": RUN_TARGET_PROPS,
            "required": ["target"],
        },
    },
    {
        "name": "poll_verify",
        "description": (
            "Check status and captured output of an asynchronous verification job started via start_verify."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "job_id": {
                    "type": "string",
                    "description": "Job identifier returned by start_verify.",
                },
                "wait_seconds": {
                    "type": "number",
                    "description": "Optional seconds to wait for completion before returning (capped at 18s).",
                },
            },
            "required": ["job_id"],
        },
    },
    {
        "name": "cancel_verify",
        "description": "Cancel a running asynchronous verification job started via start_verify.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "job_id": {
                    "type": "string",
                    "description": "Job identifier returned by start_verify.",
                },
            },
            "required": ["job_id"],
        },
    },
    {
        "name": "check_env",
        "description": "Inspect detected Java, Python, Android SDK, Xcode, and Gradle paths for yuji.",
        "inputSchema": {"type": "object", "properties": {}},
    },
    {
        "name": "list_targets",
        "description": "List all whitelisted verification targets and their exact commands.",
        "inputSchema": {"type": "object", "properties": {}},
    },
]


def handle_request(msg: dict[str, Any]) -> dict[str, Any] | None:
    req_id = msg.get("id")
    method = msg.get("method")
    params = msg.get("params") or {}

    # Notifications have no id and expect no response.
    if req_id is None:
        return None

    if method == "initialize":
        client_version = params.get("protocolVersion")
        version = client_version if isinstance(client_version, str) else DEFAULT_PROTOCOL_VERSION
        return {
            "jsonrpc": "2.0",
            "id": req_id,
            "result": {
                "protocolVersion": version,
                "capabilities": {"tools": {"listChanged": False}},
                "serverInfo": {"name": SERVER_NAME, "version": SERVER_VERSION},
            },
        }

    if method == "ping":
        return {"jsonrpc": "2.0", "id": req_id, "result": {}}

    if method == "tools/list":
        return {"jsonrpc": "2.0", "id": req_id, "result": {"tools": TOOLS_SCHEMA}}

    if method == "tools/call":
        name = params.get("name")
        arguments = params.get("arguments") or {}
        if name == "run_verify":
            result = handle_run_verify(arguments)
        elif name == "start_verify":
            result = handle_start_verify(arguments)
        elif name == "poll_verify":
            result = handle_poll_verify(arguments)
        elif name == "cancel_verify":
            result = handle_cancel_verify(arguments)
        elif name == "check_env":
            result = handle_check_env()
        elif name == "list_targets":
            result = handle_list_targets()
        else:
            return {
                "jsonrpc": "2.0",
                "id": req_id,
                "error": {"code": -32602, "message": f"Unknown tool: {name}"},
            }
        return {"jsonrpc": "2.0", "id": req_id, "result": result}

    return {
        "jsonrpc": "2.0",
        "id": req_id,
        "error": {"code": -32601, "message": f"Method not found: {method}"},
    }


def main() -> int:
    for raw_line in sys.stdin:
        line = raw_line.strip()
        if not line:
            continue
        try:
            msg = json.loads(line)
        except json.JSONDecodeError as exc:
            err = {
                "jsonrpc": "2.0",
                "id": None,
                "error": {"code": -32700, "message": f"Parse error: {exc}"},
            }
            sys.stdout.write(json.dumps(err, ensure_ascii=False) + "\n")
            sys.stdout.flush()
            continue

        response = handle_request(msg)
        if response is not None:
            sys.stdout.write(json.dumps(response, ensure_ascii=False) + "\n")
            sys.stdout.flush()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
