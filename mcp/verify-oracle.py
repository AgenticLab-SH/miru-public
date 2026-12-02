"""Verify deployed HTTP and MCP without replacing the owner's schedule snapshot."""

import json
from pathlib import Path
import subprocess
from urllib.error import HTTPError
from urllib.request import Request, urlopen


ROOT = Path.home() / ".local/share/miru-schedule"
BASE = "http://127.0.0.1:18794"
KEYS = dict(item.split("=", 1) for item in (ROOT / "credentials.env").read_text().splitlines())


def call(route, key=None, body=None, method=None):
    headers = {}
    if key:
        headers["Authorization"] = "Bearer " + KEYS[key]
    if body is not None:
        headers.update({"Content-Type": "application/json", "Accept": "application/json, text/event-stream",
                        "MCP-Protocol-Version": "2025-11-25"})
    request = Request(BASE + route, data=None if body is None else json.dumps(body).encode(),
                      method=method, headers=headers)
    try:
        with urlopen(request, timeout=8) as response:
            return response.status, json.load(response)
    except HTTPError as error:
        return error.code, json.load(error)


def main():
    assert subprocess.run(["systemctl", "--user", "is-active", "--quiet", "miru-schedule.service"]).returncode == 0
    assert subprocess.run(["systemctl", "--user", "is-enabled", "--quiet", "miru-schedule.service"]).returncode == 0
    assert call("/healthz") == (200, {"ready": True})
    assert call("/phone/inbox")[0] == 401
    assert call("/mcp")[0] == 401
    assert call("/phone/inbox", "MIRU_MCP_TOKEN")[0] == 401
    status, inbox = call("/phone/inbox", "MIRU_PHONE_TOKEN")
    assert status == 200 and isinstance(inbox["revision"], int)
    status, tools = call("/mcp", "MIRU_MCP_TOKEN",
                         {"jsonrpc": "2.0", "id": 1, "method": "tools/list", "params": {}})
    assert status == 200
    assert {item["name"] for item in tools["result"]["tools"]} == {
        "miru_list_schedules", "miru_preview_schedule", "miru_send_schedule_proposal"
    }
    print(json.dumps({"health": "ready", "anonymous": 401, "phoneRevision": inbox["revision"], "mcpTools": 3}))


if __name__ == "__main__":
    main()
