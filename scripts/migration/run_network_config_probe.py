# SPDX-License-Identifier: GPL-3.0-or-later
"""Exercise the real native network configuration service through existing TCP commands."""
import argparse
import base64
import concurrent.futures
import json
import re
from pathlib import Path
import shlex
import socket
import subprocess
import time
import uuid

from run_daemon_probe import frame, receive, request


def main():
    root = Path(__file__).resolve().parents[2]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--daemon", type=Path, default=root / "build/migration/standalone-arm64-v8a/droidvmd")
    parser.add_argument("--skip-slow", action="store_true", help="Skip the separate 35-second write-delay fixture")
    parser.add_argument("--lifecycle", action="store_true", help="Also verify actual gvswitch commands, watchdog, auto_up and crash recovery")
    args = parser.parse_args()
    nonce = uuid.uuid4().hex
    output = root / "build/migration/network-config-device" / nonce
    output.mkdir(parents=True)
    app = "cn.classfun.droidvm.migration.test"
    data = f"/data/user/0/{app}/cache/network-{nonce}"
    binary_dir = f"/data/local/tmp/droidvm-network-{nonce}"
    adb = ["adb", "-s", args.serial]
    report, processes, forwards, logs = {}, [], [], []
    active = None

    def shell(argv, **kwargs):
        return subprocess.run(adb + ["shell", shlex.join(argv)], text=True, encoding="utf-8", errors="replace",
                              capture_output=True, timeout=45, **kwargs)

    def read(path):
        return shell(["cat", path], check=True).stdout.strip()

    def config(name):
        return {"id": str(uuid.uuid4()), "name": name, "schema": 2, "bridge_name": "brtest",
                "extension": {"unicode": "\u7f51\u7edc\U0001f30f", "integer": 9007199254740993, "null": None},
                "l3": {"vlans": [], "future": {"enabled": True}}}

    def seed(text):
        source = output / "seed.json"
        source.write_text(text, encoding="utf-8")
        subprocess.run(adb + ["push", str(source), binary_dir + "/seed.json"], check=True, timeout=20)
        shell(["cp", binary_dir + "/seed.json", data + "/files/networks.json"], check=True)
        shell(["chown", uid + ":" + uid, data + "/files/networks.json"], check=True)
        shell(["chmod", "600", data + "/files/networks.json"], check=True)

    def start(fixture=False):
        nonlocal active
        executable = binary_dir + ("/fixture" if fixture else "/droidvmd")
        log_path = output / f"daemon-{len(processes)}.txt"
        log = log_path.open("w", encoding="utf-8"); logs.append(log)
        command = [executable, "--data-dir", data, "--apk", apk]
        if fixture:
            command += ["--test-write-delay-ms", "35000"]
        process = subprocess.Popen(adb + ["shell", shlex.join(command)], stdout=log, stderr=subprocess.STDOUT)
        processes.append(process)
        deadline = time.monotonic() + 15
        while time.monotonic() < deadline:
            if process.poll() is not None:
                raise RuntimeError("Daemon startup failed: " + log_path.read_text(encoding="utf-8"))
            # SIGKILL leaves discovery files behind. Wait for this invocation's
            # ready line, emitted only after recovery and discovery publication.
            ready = re.search(r"droidvmd ready pid=(\d+) port=(\d+)", log_path.read_text(encoding="utf-8"))
            if ready:
                pid, port = ready.groups()
                token = read(data + "/run/droidvmd-token.txt")
                forward = subprocess.run(adb + ["forward", "tcp:0", "tcp:" + port], check=True, capture_output=True, text=True, timeout=10)
                local = int(forward.stdout.strip()); forwards.append(local)
                active = (process, pid, executable)
                return local, token, log_path
            time.sleep(0.025)
        raise TimeoutError("Daemon readiness")

    def stop(number=15):
        nonlocal active
        process, pid, executable = active
        assert shell(["readlink", f"/proc/{pid}/exe"], check=True).stdout.strip() == executable
        shell(["kill", f"-{number}", pid], check=True)
        assert process.wait(timeout=45) == 128 + number
        active = None

    def connect(auth=True):
        sock = socket.create_connection(("127.0.0.1", port), timeout=10)
        if auth:
            assert exchange(sock, "auth", token=token)["success"]
        return sock

    def exchange(sock, command, **fields):
        value = request(command, **fields)
        sock.sendall(frame(value))
        result = receive(sock)
        assert result["request_id"] == value["request_id"], result
        return result

    try:
        test_apk = root / "migration-tests/build/outputs/apk/androidTest/debug/migration-tests-debug-androidTest.apk"
        subprocess.run(adb + ["install", "-r", "-t", str(test_apk)], check=True, timeout=60)
        shell(["run-as", app, "mkdir", "-p", data + "/files"], check=True)
        uid = shell(["stat", "-c", "%u", data], check=True).stdout.strip()
        shell(["mkdir", binary_dir], check=True)
        binaries = [(args.daemon, "droidvmd"), (root / "build/migration/standalone-arm64-v8a/droidvm_network_contract", "contract")]
        if args.lifecycle:
            binaries.append((root / "build/migration/standalone-arm64-v8a/droidvm_control_http_contract", "control"))
        if not args.skip_slow:
            binaries.append((root / "build/migration/standalone-arm64-v8a/droidvm_network_fixture", "fixture"))
        for binary, name in binaries:
            subprocess.run(adb + ["push", str(binary), binary_dir + "/" + name], check=True, timeout=30)
            shell(["chmod", "755", binary_dir + "/" + name], check=True)
        rejected = shell([binary_dir + "/droidvmd", "--test-write-delay-ms", "35000"])
        assert rejected.returncode == 1 and "invalid arguments" in rejected.stderr
        apk = shell(["pm", "path", "cn.classfun.droidvm"], check=True).stdout.strip().removeprefix("package:")
        assert apk.startswith("/") and "\n" not in apk
        existing, future = config("existing"), config("future")
        future["schema"] = 9
        legacy = {"id": str(uuid.uuid4()), "name": "legacy", "bridge_name": "legacy0", "ipv4_addresses": ["10.1.2.1/24"]}
        seed(json.dumps({"networks": [existing, future, legacy], "root_extension": {"future": True}}, ensure_ascii=False))
        port, token, _ = start()
        with connect(False) as sock:
            assert exchange(sock, "network_create", config=config("unauthorized"), authenticated=True, administrator=True)["message"] == "client is not authorized to perform this action"
            assert not exchange(sock, "network_list_interfaces", authenticated=True)["success"]
            assert not exchange(sock, "network_list_uplinks", authenticated=True)["success"]
            assert not exchange(sock, "network_list_host_addresses", authenticated=True)["success"]
            assert exchange(sock, "auth", token=token)["success"]
            cap = exchange(sock, "capabilities")
            assert cap["network_config_events"] == "invalidation-v1" and cap["service_api_minor"] >= 12
            baseline = exchange(sock, "network_config_snapshot")
            assert baseline["success"] and baseline["epoch"] == cap["epoch"]
            assert [row["name"] for row in baseline["items"]] == ["existing", "legacy"]
            assert cap["network_config_document"] == "base64-json-chunks-v1" and cap["service_api_minor"] >= 19
            page = exchange(sock, "network_config_document", max_bytes=128 << 10)
            view, epoch, cursor = page["snapshot_id"], page["epoch"], page["cursor"]
            document, seen, expected = bytearray(), 0, None
            try:
                while True:
                    assert page["success"] and (page["snapshot_id"], page["epoch"], page["cursor"]) == (view, epoch, cursor)
                    for row in page["items"]:
                        if seen == 0:
                            assert row["type"] == "metadata" and row["encoding"] == "base64-json"
                            expected = row["bytes"]
                        else:
                            assert row["type"] == "chunk" and row["offset"] == len(document)
                            document.extend(base64.b64decode(row["data"], validate=True))
                        seen += 1
                    if page["next_offset"] is None:
                        assert seen == page["total"] and len(document) == expected
                        break
                    assert page["next_offset"] == seen
                    page = exchange(sock, "resource_snapshot_page", snapshot_id=view, offset=seen, max_bytes=128 << 10)
                assert json.loads(document)["networks"] == baseline["items"]
            finally:
                assert exchange(sock, "resource_snapshot_release", snapshot_id=view)["success"]
            # Commit in the snapshot/subscription gap. A large configuration is
            # read from the fixed view, never copied into the event history.
            changed_config = dict(existing, extension={"large": "x" * 20000})
            assert exchange(sock, "network_modify", config=changed_config)["success"]
            with connect() as resources, connect() as tasks_only:
                for connection, command in ((resources, "resource_subscribe"), (tasks_only, "task_subscribe")):
                    assert exchange(connection, command, epoch=baseline["epoch"], cursor=baseline["cursor"])["success"]
                replay = receive(resources)
                assert replay["event"] == "resource_events", replay
                invalidations = [row for row in replay["events"] if row["kind"] == "network.config.invalidated"]
                assert len(invalidations) == 1 and invalidations[0]["data"] is None, replay
                assert int(invalidations[0]["seq"]) > int(baseline["cursor"])
                filtered = receive(tasks_only)
                assert filtered["event"] == "task_events" and filtered["events"] == [], filtered
                assert filtered["cursor"] == replay["cursor"]
                assert exchange(resources, "resource_unsubscribe")["success"]
                assert exchange(tasks_only, "task_unsubscribe")["success"]
            frozen = exchange(sock, "resource_snapshot_page", snapshot_id=baseline["snapshot_id"], offset=0)
            assert frozen["items"] == baseline["items"] and frozen["cursor"] == baseline["cursor"]
            assert exchange(sock, "network_config_snapshot", max_bytes=16448)["error"]["code"] == "RESOURCE_EXHAUSTED"
            updated = exchange(sock, "network_config_snapshot")
            assert updated["items"][0]["extension"]["large"] == "x" * 20000
            assert exchange(sock, "network_modify", config=existing)["success"]
            # Reconnect with the last processed cursor; the intervening commit
            # survives the first subscriber's connection lifetime.
            with connect() as resources:
                assert exchange(resources, "resource_subscribe", epoch=baseline["epoch"], cursor=replay["cursor"])["success"]
                tail = receive(resources)
                assert tail["event"] == "resource_events"
                assert len([row for row in tail["events"] if row["kind"] == "network.config.invalidated"]) == 1
                assert exchange(resources, "resource_unsubscribe")["success"]
            for view in (baseline, updated):
                assert exchange(sock, "resource_snapshot_release", snapshot_id=view["snapshot_id"])["success"]
            report["network_snapshot_replay_reconnect_large_config_task_filter"] = True
            assert cap["network_config_update"] == "compare-config-v1" and cap["service_api_minor"] >= 17
            observed = exchange(sock, "network_config_get", network_id=existing["id"])
            assert observed["success"] and "state" not in observed["config"]
            edited = dict(observed["config"], name="conditional-edit")
            saved = exchange(sock, "network_config_update", expected=observed["config"], config=edited)
            assert saved["success"] and saved["network_id"] == existing["id"]
            stale = exchange(sock, "network_config_update", expected=observed["config"], config=observed["config"])
            assert stale["error"]["code"] == "CONFLICT"
            assert exchange(sock, "network_config_get", network_id=existing["id"])["config"] == edited
            assert exchange(sock, "network_config_update", config=edited)["error"]["code"] == "INVALID_ARGUMENT"
            assert exchange(sock, "network_config_update", expected=edited, config=observed["config"])["success"]
            report["conditional_network_edit"] = True
            assert cap["network_config_import"] == "conditional-chunks-v1" and cap["service_api_minor"] >= 18
            batch = json.dumps({"operations": [{"expected": observed["config"], "config": edited}]}).encode()
            staged = exchange(sock, "network_config_import_begin", bytes=len(batch))
            assert staged["success"] and staged["chunk_bytes"] == 48 << 10
            for offset in range(0, len(batch), staged["chunk_bytes"]):
                chunk = batch[offset:offset + staged["chunk_bytes"]]
                assert exchange(sock, "network_config_import_append", upload_id=staged["upload_id"],
                                offset=offset, data=base64.b64encode(chunk).decode())["received"] == offset + len(chunk)
            imported = exchange(sock, "network_config_import_commit", upload_id=staged["upload_id"])
            assert imported["success"] and imported["network_ids"] == [existing["id"]]
            assert exchange(sock, "network_config_import_commit", upload_id=staged["upload_id"])["error"]["code"] == "NOT_FOUND"
            assert exchange(sock, "network_config_get", network_id=existing["id"])["config"] == edited
            assert exchange(sock, "network_config_update", expected=edited, config=observed["config"])["success"]
            report["chunked_network_import"] = True
            assert cap["network_runtime"] is False and cap["network_config_persistence"] is True
            assert all(name in cap["commands"] for name in ("network_create", "network_modify", "network_list", "network_info", "network_exists"))
            assert "network_delete" in cap["commands"] and cap["network_delete"] and cap["network_live_details"]
            assert cap["network_lifecycle_backends"] == ["gvisor", "linux-l3"] and cap["network_watchdog"] and cap["network_auto_up"]
            assert all(name in cap["commands"] for name in ("network_start", "network_stop", "network_status", "network_tool_log"))
            assert cap["network_host_interfaces"] is True and "network_list_interfaces" in cap["commands"]
            assert cap["network_uplinks"] and cap["network_host_addresses"] and cap["service_api_minor"] >= 5
            assert all(name in cap["commands"] for name in ("network_list_uplinks", "network_list_host_addresses"))
            # Missing tool must surface an error, not a successful empty list.
            assert exchange(sock, "network_list_interfaces")["error"]["code"] == "IO_ERROR"
            assert exchange(sock, "network_list_host_addresses")["error"]["code"] == "IO_ERROR"
            assert exchange(sock, "network_list_uplinks")["success"]  # sysfs discovery is independent of netbox
            shell(["mkdir", data + "/bin"], check=True)
            shell(["cp", "/data/user/0/cn.classfun.droidvm/bin/netbox", data + "/bin/netbox"], check=True)
            shell(["chmod", "700", data + "/bin/netbox"], check=True)
            raw_links = json.loads(shell([data + "/bin/netbox", "link-list"], check=True).stdout)
            expected_names = {row["ifname"] for row in raw_links if row["ifname"] != "lo" and row["kind"] != "bridge"}
            interfaces = exchange(sock, "network_list_interfaces")["data"]
            assert {row["name"] for row in interfaces} == expected_names
            assert all(set(row) == {"name", "state", "master"} and row["state"] == row["state"].upper() for row in interfaces)
            uplinks = exchange(sock, "network_list_uplinks")["data"]
            assert [row["id"] for row in uplinks["identifiers"]] == ["WiFi", "Ethernet", "Tethering"]
            assert [row["bridgeable"] for row in uplinks["identifiers"]] == [False, True, True]
            names = {row["ifname"] for row in raw_links}
            assert all(set(row) == {"id", "name", "bridgeable"} and (not row["name"] or row["name"] in names) for row in uplinks["identifiers"])
            assert all(set(row) == {"name", "bridgeable"} and row["name"] in names for row in uplinks["devices"])
            raw_addresses = json.loads(shell([data + "/bin/netbox", "addr-list"], check=True).stdout)
            bridges = {row["ifname"] for row in raw_links if row["kind"] == "bridge"}
            prefixes = ("wlan", "rmnet_data", "tun", "eth", "ap", "swlan", "softap", "rndis", "usb", "bt-pan")
            expected_addresses = [dict(addr=row["local"], ifname=row["ifname"], family=row["family"])
                for row in raw_addresses if row.get("local") and row.get("ifname", "").startswith(prefixes)
                and row.get("scope") == "global" and row["ifname"] not in bridges
                and row.get("metric") != 4243672773 and row.get("family") in (4, 6) and not row.get("temporary", False)
                and not (row.get("noprefixroute", False) and row.get("prefixlen") == (32 if row["family"] == 4 else 128))]
            host_addresses = exchange(sock, "network_list_host_addresses")["data"]
            assert host_addresses == expected_addresses, (host_addresses, expected_addresses)
            (output / "host-discovery.json").write_text(json.dumps(dict(uplinks=uplinks, addresses=host_addresses, raw_addresses=raw_addresses), indent=2), encoding="utf-8")
            report["uplink_and_host_address_commands_match_live_kernel_snapshot"] = True
            report["real_host_interface_enumeration_auth_and_tool_failure"] = True
            # Exercise a slow real child through this new command's dispatch
            # path. Only the isolated test directory's netbox is replaced.
            sleeper = output / "slow-netbox"
            sleeper.write_bytes(b"#!/system/bin/sh\nexec /system/bin/sleep 12\n")
            subprocess.run(adb + ["push", str(sleeper), data + "/bin/slow-netbox"], check=True, timeout=20)
            shell(["chmod", "700", data + "/bin/slow-netbox"], check=True)
            shell(["mv", data + "/bin/netbox", data + "/bin/real-netbox"], check=True)
            shell(["mv", data + "/bin/slow-netbox", data + "/bin/netbox"], check=True)
            def slow_query():
                with connect() as slow:
                    slow.settimeout(20)
                    return exchange(slow, "network_list_host_addresses")
            # Native steady-clock budgets exclude deep suspend, whereas the
            # Windows client's deadline includes it. Hold only our bounded test
            # wake lock during this comparison; restore without changing display
            # or global stay-awake settings. The kernel expires it in 30 seconds.
            wake_name = "droidvm-netprobe-" + nonce
            shell(["sh", "-c", 'printf "%s" "$1" > /sys/power/wake_lock', "sh", wake_name + " 30000000000"], check=True)
            try:
                with concurrent.futures.ThreadPoolExecutor(max_workers=1) as pool:
                    started = time.monotonic()
                    pending = pool.submit(slow_query)
                    time.sleep(0.2)
                    ping_start = time.monotonic()
                    assert exchange(sock, "ping", request="PING")["response"] == "PONG"
                    latency = time.monotonic() - ping_start
                    assert latency < 1
                    assert not pending.done(), pending.result()
                    timed_out = pending.result(timeout=15)
                    assert timed_out["error"]["code"] == "UNAVAILABLE", timed_out
                    assert time.monotonic() - started < 13
            finally:
                shell(["sh", "-c", 'printf "%s" "$1" > /sys/power/wake_unlock', "sh", wake_name], check=True)
            shell(["mv", data + "/bin/real-netbox", data + "/bin/netbox"], check=True)
            assert exchange(sock, "network_list_interfaces")["success"]
            assert exchange(sock, "network_list_host_addresses")["success"]
            report["tool_timeout_ping_seconds"] = latency
            report["tool_timeout_releases_worker_and_query_recovers"] = True
            rows = exchange(sock, "network_list")["data"]
            assert [row["name"] for row in rows] == ["existing", "legacy"] and all(row["state"] == "stopped" for row in rows)
            assert exchange(sock, "network_info", network_id=existing["id"])["data"]["state"] == "STOPPED"
            assert exchange(sock, "network_exists", network_id="bad")["exists"] is False
            for value, expected in ((None, "null"), (123, "123"), (True, "true"), ([], "[]")):
                reply = exchange(sock, "network_exists", network_id=value)
                assert reply["exists"] is False and reply["network_id"] == expected
                assert exchange(sock, "network_info", network_id=value)["message"] == "internal error"
            assert exchange(sock, "network_info", network_id="bad")["message"] == "internal error"
            assert exchange(sock, "network_info")["message"] == "missing network_id"
            assert exchange(sock, "network_create")["message"] == "missing config"
            created = config("created")
            assert exchange(sock, "network_create", config=created)["network_id"] == created["id"]
            assert exchange(sock, "network_create", config=created)["message"] == "failed to create network"
            bad_duplicate = dict(created, bridge_name="bad bridge")
            assert exchange(sock, "network_create", config=bad_duplicate)["message"] == "failed to create network"
            edit = {key: value for key, value in created.items() if key not in ("extension", "l3")}
            edit["name"] = "edited"
            assert exchange(sock, "network_modify", config=edit)["success"]
            info = exchange(sock, "network_info", network_id=created["id"])["data"]
            assert info["extension"] == created["extension"] and info["l3"]["future"] == {"enabled": True}
            edit["name"] = "existing"
            assert exchange(sock, "network_modify", config=edit)["message"] == "internal error"
            assert exchange(sock, "network_info", network_id=created["id"])["data"]["name"] == "edited"
            assert exchange(sock, "network_modify", config=config("missing"))["message"] == "failed to modify network"
        stored = json.loads(read(data + "/files/networks.json"))
        assert stored["root_extension"] == {"future": True} and stored["networks"][1] == future
        assert shell(["stat", "-c", "%u:%g:%a", data + "/files/networks.json"], check=True).stdout.strip() == f"{uid}:{uid}:600"
        shell(["run-as", app, "cat", data + "/files/networks.json"], check=True)
        report["legacy_commands_migration_auth_unknowns_app_readable"] = True
        duplicate = config("concurrent")
        def attempt(_):
            with connect() as sock:
                return exchange(sock, "network_create", config=duplicate)
        with concurrent.futures.ThreadPoolExecutor(max_workers=12) as pool:
            results = list(pool.map(attempt, range(12)))
        assert sum(result["success"] for result in results) == 1
        assert all(result["success"] or result["message"] == "failed to create network" for result in results)
        # adb forward closes the entire channel on host SHUT_WR. Exercise real
        # TCP half-close from a device-local client instead of testing adb.
        half_result = shell([binary_dir + "/contract", "--half-close", read(data + "/run/droidvmd-port.txt"), token], check=True)
        half = {"id": json.loads(half_result.stdout)["network_id"]}
        report["twelve_concurrent_creates_and_half_close"] = True
        stop()
        port, token, _ = start()
        with connect() as sock:
            stale = exchange(sock, "resource_subscribe", epoch=baseline["epoch"], cursor=baseline["cursor"])
            assert stale["error"]["code"] == "RESYNC_REQUIRED", stale
            report["resource_restart_epoch_resync"] = True
            assert exchange(sock, "network_exists", network_id=created["id"])["exists"]
            assert exchange(sock, "network_exists", network_id=half["id"])["exists"]
        if args.lifecycle:
            switch = dict(config("runtime switch"), bridge_type="gvisor")
            independent = dict(config("independent switch"), bridge_type="gvisor")

            def status(sock):
                reply = exchange(sock, "network_status", network_id=switch["id"])
                assert reply["success"], reply
                return reply

            def running(sock, previous=0):
                deadline = time.monotonic() + 15
                while True:
                    value = status(sock)
                    if value["runtime_state"] == "RUNNING" and int(value["runtime_generation"]) > previous:
                        return value
                    assert time.monotonic() < deadline, value
                    time.sleep(0.05)

            def runtime_directory():
                entries = json.loads(read(data + "/run/network-runtime.json"))["switches"]
                return data + "/run/" + next(row["name"] for row in entries if row["owner"] == switch["id"])

            def lifecycle_call(sock, command, network_id):
                # A maintenance tick holds the same operation lock as stop.
                # Retry only that explicit busy response, never cleanup errors
                # or a conflict about resource ownership/configuration.
                deadline = time.monotonic() + 8
                while True:
                    reply = exchange(sock, command, network_id=network_id)
                    report["last_" + command + "_reply"] = reply
                    if (reply.get("error", {}).get("code") != "CONFLICT"
                            or reply.get("message") != "Network operation already in progress"):
                        return reply
                    key = command + "_busy_retries"
                    report[key] = report.get(key, 0) + 1
                    report["last_" + command + "_busy_reply"] = reply
                    assert time.monotonic() < deadline, reply
                    time.sleep(0.05)

            def stop_network(sock, network_id):
                return lifecycle_call(sock, "network_stop", network_id)

            def start_network(sock, network_id):
                return lifecycle_call(sock, "network_start", network_id)

            with connect(False) as unauthorized:
                for name in ("network_start", "network_stop", "network_status", "network_tool_log"):
                    assert not exchange(unauthorized, name, network_id=switch["id"], tool="gvswitch")["success"]
            with connect() as sock:
                assert exchange(sock, "network_create", config=switch)["success"]
                assert exchange(sock, "network_create", config=independent)["success"]
                assert exchange(sock, "network_start", network_id="missing")["message"] == "network missing not found"
                assert exchange(sock, "network_start")["message"] == "missing network_id"
                assert exchange(sock, "network_start", network_id=switch["id"])["error"]["code"] == "UNAVAILABLE"
                assert status(sock)["runtime_state"] == "STOPPED" and status(sock)["runtime_error"]
                shell(["cp", "/data/user/0/cn.classfun.droidvm/bin/gvswitch", data + "/bin/gvswitch"], check=True)
                shell(["chmod", "700", data + "/bin/gvswitch"], check=True)
                first = start_network(sock, switch["id"])
                assert first["success"] and first["state"] == "running" and first["tools"][0]["running"], first
                repeated = start_network(sock, switch["id"])
                assert repeated["success"] and repeated["runtime_generation"] == first["runtime_generation"], repeated
                assert exchange(sock, "network_modify", config=switch)["error"]["code"] == "CONFLICT"
                info = exchange(sock, "network_info", network_id=switch["id"])["data"]
                assert info["state"] == "RUNNING" and info["tools"][0]["key"] == "gvswitch"
                assert isinstance(exchange(sock, "network_tool_log", network_id=switch["id"], tool="gvswitch")["lines"], list)
                assert exchange(sock, "network_tool_log", network_id=switch["id"], tool="unknown")["error"]["code"] == "NOT_FOUND"
                # Keep the real helper alive but make its private API socket
                # unavailable. The watchdog must inspect the control plane,
                # retain the config lease on failure, then recover after backoff.
                unavailable = runtime_directory()
                shell(["mv", unavailable + "/s", unavailable + "/s-unavailable"], check=True)
                try:
                    deadline = time.monotonic() + 12
                    while True:
                        degraded = status(sock)
                        if degraded["runtime_state"] == "FAILED":
                            break
                        assert time.monotonic() < deadline, degraded
                        time.sleep(0.05)
                    assert degraded["desired_running"] and degraded["runtime_error"] and degraded["tools"][0]["running"], degraded
                    started = time.monotonic()
                    assert exchange(sock, "ping", request="PING")["response"] == "PONG"
                    report["refresh_failure_ping_seconds"] = time.monotonic() - started
                    assert report["refresh_failure_ping_seconds"] < 1
                    assert exchange(sock, "network_modify", config=switch)["error"]["code"] == "CONFLICT"
                finally:
                    shell(["mv", unavailable + "/s-unavailable", unavailable + "/s"], check=True)
                refreshed = running(sock, int(degraded["runtime_generation"]))
                assert int(refreshed["tools"][0]["generation"]) > int(first["tools"][0]["generation"])
                assert runtime_directory() != unavailable
                first = refreshed
                report["live_helper_api_loss_detected_and_recovered_by_watchdog"] = True
                old_directory = runtime_directory()
                # Native fixture verifies inherited marker and uses pidfd. Never
                # signal a helper using a PID read by the Python test runner.
                shell([binary_dir + "/control", "--recover-helper", old_directory], check=True)
                recovered = running(sock, int(first["runtime_generation"]))
                assert int(recovered["tools"][0]["generation"]) > int(first["tools"][0]["generation"])
                assert runtime_directory() != old_directory
                assert shell(["test", "-e", old_directory]).returncode != 0
                retained_directory = runtime_directory()
                shell(["touch", retained_directory + "/retained"], check=True)
                stopped = stop_network(sock, switch["id"])
                assert stopped["error"]["code"] == "IO_ERROR", stopped
                failed = status(sock)
                assert failed["state"] == "stopping" and failed["runtime_state"] == "FAILED" and not failed["desired_running"]
                started = start_network(sock, independent["id"])
                assert started["success"], started
                stopped = stop_network(sock, independent["id"])
                assert stopped["success"], stopped
                time.sleep(0.8)
                assert status(sock)["runtime_generation"] == failed["runtime_generation"]
                shell(["rm", retained_directory + "/retained"], check=True)
                stopped = stop_network(sock, switch["id"])
                assert stopped["state"] == "stopped", stopped
                report["lifecycle_auth_readiness_idempotency_logs_watchdog_and_cleanup_retry"] = True

                # Run a live helper without its API, in only this test's bin.
                shell(["mv", data + "/bin/gvswitch", data + "/bin/real-gvswitch"], check=True)
                subprocess.run(adb + ["push", str(sleeper), data + "/bin/gvswitch"], check=True, timeout=20)
                shell(["chmod", "700", data + "/bin/gvswitch"], check=True)
                def slow_start():
                    with connect() as client:
                        return exchange(client, "network_start", network_id=switch["id"])
                wake_name = "droidvm-startprobe-" + nonce
                shell(["sh", "-c", 'printf "%s" "$1" > /sys/power/wake_lock', "sh", wake_name + " 20000000000"], check=True)
                try:
                    with concurrent.futures.ThreadPoolExecutor(max_workers=1) as pool:
                        pending = pool.submit(slow_start)
                        deadline = time.monotonic() + 3
                        while status(sock)["runtime_state"] != "STARTING":
                            assert time.monotonic() < deadline
                            time.sleep(0.02)
                        started = time.monotonic()
                        assert exchange(sock, "ping", request="PING")["response"] == "PONG"
                        assert time.monotonic() - started < 1 and not pending.done()
                        assert exchange(sock, "network_start", network_id=switch["id"])["error"]["code"] == "CONFLICT"
                        assert pending.result(timeout=8)["error"]["code"] == "UNAVAILABLE"
                finally:
                    shell(["sh", "-c", 'printf "%s" "$1" > /sys/power/wake_unlock', "sh", wake_name], check=True)
                    shell(["mv", data + "/bin/real-gvswitch", data + "/bin/gvswitch"], check=True)
                assert status(sock)["runtime_state"] == "STOPPED"
                switch["auto_up"] = True
                assert exchange(sock, "network_modify", config=switch)["success"]
                report["slow_start_keeps_ping_and_status_responsive"] = True
            stop()
            port, token, _ = start()
            with connect() as sock:
                running(sock)
                before_crash = runtime_directory()
            stop(9)
            port, token, _ = start()
            with connect() as sock:
                running(sock)
                assert runtime_directory() != before_crash
                assert shell(["test", "-e", before_crash]).returncode != 0
                stopped = stop_network(sock, switch["id"])
                assert stopped["success"], stopped
                switch["auto_up"] = False
                assert exchange(sock, "network_modify", config=switch)["success"]
                started = start_network(sock, switch["id"])
                assert started["success"], started
            stop()  # graceful daemon shutdown must also stop an active switch
            assert json.loads(read(data + "/run/network-runtime.json"))["switches"] == []
            port, token, _ = start()
            with connect() as sock:
                assert status(sock)["runtime_state"] == "STOPPED"
            report["auto_up_daemon_sigkill_recovery_and_graceful_shutdown"] = True
        stop()
        backup = json.loads(read(data + "/files/networks.json.bak"))
        seed("{broken")
        port, token, _ = start()
        with connect() as sock:
            expected = [row["id"] for row in backup["networks"] if row.get("schema") == 2]
            assert [row["id"] for row in exchange(sock, "network_list")["data"]] == expected
            assert exchange(sock, "network_create", config=config("after recovery"))["success"]
        assert read(data + "/files/networks.json.corrupt") == "{broken"
        report["restart_and_corrupt_primary_recovery"] = True
        stop()
        if not args.skip_slow:
            port, token, log_path = start(True)
            slow, flood = connect(), connect()
            delayed, second = config("delayed durable operation"), config("second queued operation")
            slow.sendall(frame(request("network_create", config=delayed)))
            deadline = time.monotonic() + 5
            while "fixture write delay started" not in log_path.read_text(encoding="utf-8"):
                assert time.monotonic() < deadline
                time.sleep(0.02)
            batch = [request("network_create", config=second)] + [request("network_list") for _ in range(12)]
            ping = request("ping", request="PING")
            started = time.monotonic()
            flood.sendall(b"".join(frame(value) for value in batch + [ping]))
            refusals = 0
            while True:
                reply = receive(flood)
                if reply["request_id"] == ping["request_id"]:
                    assert reply["response"] == "PONG"
                    break
                assert reply["error"]["code"] == "RESOURCE_EXHAUSTED"
                refusals += 1
            latency = time.monotonic() - started
            assert refusals >= 5 and latency < 1.0, (refusals, latency)
            budget_client, rejected_client = connect(), connect()
            budget_ping = request("ping", request="PING")
            budget_client.sendall(b"".join(frame(request("network_list")) for _ in range(8)) + frame(budget_ping))
            assert receive(budget_client)["request_id"] == budget_ping["request_id"]
            # Seven list responses reserved on flood plus eight here nearly
            # consume 32 MiB. A different connection cannot bypass the budget.
            assert exchange(rejected_client, "network_list")["error"]["code"] == "RESOURCE_EXHAUSTED"
            assert exchange(rejected_client, "ping", request="PING")["response"] == "PONG"
            budget_client.close(); rejected_client.close()
            report["global_response_reservations_bound_all_connections"] = True
            flood.close()
            slow.settimeout(30)
            started = time.monotonic()
            try:
                receive(slow)
                raise AssertionError("Delayed request unexpectedly completed within client deadline")
            except socket.timeout:
                assert time.monotonic() - started >= 29.5
            finally:
                slow.close()
            with connect() as observer:
                assert exchange(observer, "ping", request="PING")["response"] == "PONG"
                for target in (delayed["id"], second["id"]):
                    deadline = time.monotonic() + 12
                    while True:
                        result = exchange(observer, "network_exists", network_id=target)
                        if result.get("success") and result.get("exists"):
                            break
                        # The deliberately saturated global reservation also
                        # protects queries until completed old requests drain.
                        if not result.get("success"):
                            assert result["error"]["code"] == "RESOURCE_EXHAUSTED", result
                        assert time.monotonic() < deadline, result
                        time.sleep(0.05)
                assert exchange(observer, "task_snapshot")["items"] == []
            report["slow_write_ping_seconds"] = latency
            report["per_client_capacity_refusals"] = refusals
            report["real_config_commit_survives_30s_client_deadline_and_disconnect"] = True
            stop()
        report["passed"] = True
    finally:
        if active is not None:
            try:
                stop()
            except Exception as error:
                report["cleanup_error"] = str(error)
                report["passed"] = False
        for process in processes:
            if process.poll() is None:
                process.kill(); process.wait(timeout=5)
        for log in logs:
            log.close()
        for local in forwards:
            subprocess.run(adb + ["forward", "--remove", f"tcp:{local}"], capture_output=True, timeout=10)
        (output / "result.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
        print("Results:", output)
        if report.get("passed"):
            shell(["rm", "-f", data + "/run/droidvmd.lock", data + "/cache/daemon.log",
                   data + "/bin/netbox",
                   data + "/bin/gvswitch", data + "/run/network-runtime.json", data + "/run/network-runtime.json.bak", data + "/run/audio_devices",
                   data + "/files/networks.json", data + "/files/networks.json.bak", data + "/files/networks.json.corrupt",
                   binary_dir + "/droidvmd", binary_dir + "/fixture", binary_dir + "/contract", binary_dir + "/control", binary_dir + "/seed.json"], check=True)
            shell(["rmdir", data + "/run", data + "/cache", data + "/files", data + "/bin", data, binary_dir], check=True)
    assert report.get("passed"), report
    print("PASS: persistent network configuration, legacy TCP and bounded asynchronous dispatch")


if __name__ == "__main__":
    main()
