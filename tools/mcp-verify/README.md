# yuji-verify MCP Server

零外部依赖的本地 stdio MCP Server，只暴露 `yuji` 仓库的白名单构建、单测和数据门禁命令（不允许执行任意 shell），并自动补齐 macOS GUI 客户端启动时常缺失的 `PATH`、`JAVA_HOME`、`ANDROID_HOME`。

## 提供的工具

- `check_env`：检查解析到的 Java、Python、Android SDK、Xcode、Gradle 路径与 bundle 状态。
- `list_targets`：列出所有允许执行的验证目标。
- `run_verify`：同步执行白名单目标（适合耗时 < 20s 的脚本门禁）。
- `start_verify`：异步启动白名单目标并立即返回 `job_id`（推荐用于 `jvm_test`、`android_debug`、`ios_framework`、`check_all` 等长耗时 Gradle 任务，避免触发客户端 25s 工具超时）。
- `poll_verify`：按 `job_id` 查询异步任务状态与输出，支持 `wait_seconds`（单次上限 18s）长轮询。
- `cancel_verify`：中止正在运行的异步验证任务。

### 白名单目标
- `jvm_test`（支持 `test_filter`、`offline`）
- `android_debug`（支持 `offline`）
- `ios_framework`（支持 `offline`）
- `check_all`（`bash scripts/check.sh`）
- `python_tests`
- `i18n_and_packs`
- `verify_split`
- `check_equivalence`
- `verify_bundle`
- `test_gate`

## 在 MCP 客户端中注册

```json
{
  "mcpServers": {
    "yuji-verify": {
      "command": "/opt/homebrew/bin/python3",
      "args": ["<path-to-yuji>/tools/mcp-verify/server.py"]
    }
  }
}
```

如需指定特定的 Python 虚拟环境（例如装有 `pyyaml` 的环境），可加环境变量：

```json
"env": {
  "YUJI_PYTHON": "/path/to/venv/bin/python3"
}
```

## 自测

```bash
python3 -m unittest tools/mcp-verify/test_server.py -v
```
