#!/usr/bin/env python3
"""Local k6 characterization using the existing isolated system-test lifecycle."""

import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
import importlib.util
import hashlib
import json
import os
from pathlib import Path
import sys
import threading
import time
import traceback
import urllib.error
import uuid

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[2]
ASSETS = Path(__file__).resolve().parent
K6 = "grafana/k6:2.3.0@sha256:2dd4756ec6e14e62778916e1eb850108e4b499304c02df56760fa0bdb0fba0b8"
spec = importlib.util.spec_from_file_location("system_gate", ROOT / "infrastructure/system-tests/run.py")
system = importlib.util.module_from_spec(spec)
spec.loader.exec_module(system)


def characterize(suite, args):
    report = {"runId": suite.run_id, "profile": args.profile, "label": args.label,
              "timestamp": datetime.now(timezone.utc).isoformat(), "tool": K6, "scenarios": []}
    report["sourceCommit"] = suite.execute(["git", "-c", "safe.directory=" + ROOT.as_posix(), "rev-parse", "HEAD"]).stdout.strip()
    report["harnessSha256"] = {path.name: hashlib.sha256(path.read_bytes()).hexdigest()
                               for path in [ASSETS / "run.py", ASSETS / "load.js"]}
    report["sourceDirty"] = bool(suite.execute(["git", "-c", "safe.directory=" + ROOT.as_posix(), "status", "--porcelain"]).stdout)
    report["docker"] = json.loads(suite.execute([suite.docker, "info", "--format", '{{json .}}']).stdout)
    # Keep only technical capacity, never daemon paths, machine names or registry configuration.
    report["docker"] = {name: report["docker"][name] for name in ["ServerVersion", "NCPU", "MemTotal"]}
    report["result"] = "RUNNING"
    output = suite.directory / "performance.json"
    stop = threading.Event()
    samples = []

    def sample():
        while not stop.wait(5):
            try:
                values = suite.prometheus('{__name__=~"process_cpu_usage|jvm_memory_used_bytes|jvm_threads_live_threads|hikaricp_connections_active|hikaricp_connections_pending|hikaricp_connections_max"}')
                for series in values:
                    series["value"][0] = str(series["value"][0])
                container_ids = suite.compose("ps", "-q").stdout.split()
                load_ids = suite.execute([suite.docker, "ps", "--filter", "label=commercecore.performance=" + suite.run_id, "-q"]).stdout.split()
                containers = suite.execute([suite.docker, "stats", "--no-stream", "--format", "{{json .}}", *container_ids, *load_ids], timeout=20, check=False)
                samples.append({"time": time.time(), "values": values,
                                "containers": [json.loads(line) for line in containers.stdout.splitlines()]})
            except (system.Failure, urllib.error.URLError, TimeoutError, ConnectionError):
                samples.append({"time": time.time(), "unavailable": True})

    def load(name, scenario, vus, *, duration="30s", iterations=0, direct=False, allow_failure=False):
        directory = suite.directory / name
        directory.mkdir()
        environment = suite.env.copy()
        fixture = {"base": "http://catalog-service:8080" if direct else "http://api-gateway:8080",
                   "token": suite.buyer["accessToken"], "productId": product["id"],
                   "credentials": {"email": suite.buyer["email"], "password": suite.buyer["password"]},
                   "checkouts": planned}
        environment.update({"PERF_FIXTURE": json.dumps(fixture), "PERF_SCENARIO": scenario,
                            "PERF_VUS": str(vus), "PERF_DURATION": duration, "PERF_ITERATIONS": str(iterations)})
        command = [suite.docker, "run", "--rm", "--label", "commercecore.performance=" + suite.run_id,
                   "--network", suite.project + "_backend", "--memory", "256m", "--cpus", "1",
                   "--cap-drop", "ALL", "--security-opt", "no-new-privileges:true", "--read-only", "--tmpfs", "/tmp:rw,nosuid,size=32m",
                   "--mount", f"type=bind,source={ASSETS},target=/scripts,readonly",
                   "--mount", f"type=bind,source={directory},target=/results",
                   "--env", "PERF_FIXTURE", "--env", "PERF_SCENARIO", "--env", "PERF_VUS", "--env", "PERF_DURATION", "--env", "PERF_ITERATIONS",
                   "--env", "K6_NO_USAGE_REPORT=true", "--env", "K6_WEB_DASHBOARD=false", K6,
                   "run", "--quiet", "/scripts/load.js"]
        started = time.time()
        result = suite.execute(command, environment=environment, timeout=220, check=False)
        system.require((directory / "summary.json").is_file(), "k6 summary missing for " + name)
        summary = json.loads((directory / "summary.json").read_text())
        metrics = summary["metrics"]
        entry = {"name": name, "scenario": scenario, "vus": vus, "seconds": round(time.time() - started, 2),
                 "exit": result.returncode, "metrics": metrics}
        report["scenarios"].append(entry)
        output.write_text(json.dumps(report, indent=2) + "\n")
        print("MEASURED", name, "VUs", vus, "exit", result.returncode, flush=True)
        system.require(allow_failure or result.returncode == 0, "k6 correctness/error threshold failed for " + name)
        return entry

    sampler = None
    try:
        with suite.scenario("isolated performance readiness"):
            suite.build_fixture()
            suite.setup()
            suite.admin = suite.actor("perf-admin", admin=True)
            suite.buyer = suite.actor("perf-buyer")
            product = suite.product("perf", 1000)
            planned = []
            count = 2 if args.profile == "smoke" else 20
            for index in range(count):
                cart = suite.api("/api/v1/carts", "POST", {}, suite.buyer, 201)
                suite.api(f"/api/v1/carts/{cart['id']}/items", "POST", {"productId": product["id"], "quantity": 1}, suite.buyer)
                key = f"e2e-{suite.run_id}-load-{index}"
                suite.fixtures["keys"].append(key)
                suite.save_journal()
                planned.append({"cartId": cart["id"], "key": key})
            for index in range(49):
                label = f"E2E-{suite.run_id}-read-{index}"
                suite.fixtures["skus"].append(label)
                suite.save_journal()
                suite.api("/api/v1/products", "POST", {"categoryId": product["categoryId"], "sku": label,
                          "name": f"Reference product {index:03d}", "slug": label, "description": None,
                          "price": "12.3400", "currency": "RON"}, suite.admin, 201)
            report["readyAt"] = datetime.now(timezone.utc).isoformat()
            suite.log_privacy()
        sampler = threading.Thread(target=sample, daemon=True)
        sampler.start()
        with suite.scenario("separate cold-start warmup"):
            load("warmup", "catalog", 1 if args.profile == "smoke" else 5,
                 duration="10s" if args.profile == "smoke" else "30s")
        with suite.scenario("k6 public reads and direct service comparison"):
            load("catalog-gateway", "catalog", 1 if args.profile == "smoke" else 5, duration="5s" if args.profile == "smoke" else "30s")
            load("catalog-direct", "catalog", 1 if args.profile == "smoke" else 5, duration="5s" if args.profile == "smoke" else "30s", direct=True)
            load("categories-gateway", "categories", 1 if args.profile == "smoke" else 5, duration="5s" if args.profile == "smoke" else "15s")
            load("categories-direct", "categories", 1 if args.profile == "smoke" else 5, duration="5s" if args.profile == "smoke" else "15s", direct=True)
        if args.profile == "stress":
            with suite.scenario("bounded read saturation exploration"):
                for vus in [1, 5, 10, 25, 50]:
                    recent = samples[-3:]
                    pending = any(float(series["value"][1]) > 0 for item in recent for series in item.get("values", [])
                                  if series["metric"]["__name__"] == "hikaricp_connections_pending")
                    cpu = max([float(series["value"][1]) for item in recent for series in item.get("values", [])
                               if series["metric"]["__name__"] == "process_cpu_usage"] or [1])
                    memory = max([float(container["MemPerc"].rstrip("%")) for item in recent
                                  for container in item.get("containers", [])] or [100])
                    generator_cpu = max([float(container["CPUPerc"].rstrip("%")) for item in recent
                                         for container in item.get("containers", []) if container["Name"] not in system.APPS
                                         and "system-resilience" not in container["Name"]] or [0])
                    if vus > 1 and (pending or cpu >= 0.8 or memory >= 85 or generator_cpu >= 90):
                        report["stressStopReason"] = {"beforeVus": vus, "pendingObserved": pending,
                                                      "maxApplicationCpuFraction": cpu, "maxContainerMemoryPercent": memory,
                                                      "maxGeneratorCpuPercent": generator_cpu}
                        break
                    measured = load("catalog-stress-" + str(vus), "catalog", vus, duration="30s", allow_failure=True)
                    if measured["exit"] != 0:
                        report["stressStoppedAtVus"] = vus
                        break
            with suite.scenario("moderate read traffic across one downstream restart"):
                with ThreadPoolExecutor(max_workers=1) as executor:
                    active = executor.submit(load, "catalog-restart", "catalog", 5, duration="60s", allow_failure=True)
                    time.sleep(10)
                    old_address = suite.compose("exec", "-T", "catalog-service", "hostname", "-i").stdout.strip().split()[0]
                    suite.compose("stop", "catalog-service")
                    suite.compose("rm", "-f", "catalog-service")
                    holder = suite.project + "-dns-" + suite.run_id
                    try:
                        # Occupy only the removed test endpoint's address so this restart really changes DNS.
                        suite.execute([suite.docker, "run", "-d", "--rm", "--name", holder,
                                       "--label", "commercecore.performance=" + suite.run_id,
                                       "--network", suite.project + "_backend", "--ip", old_address,
                                       "--memory", "16m", "--cpus", "0.1", "--cap-drop", "ALL",
                                       "--security-opt", "no-new-privileges:true", "--read-only",
                                       "--entrypoint", "/bin/sh", K6, "-c", "exec sleep 120"])
                        suite.compose("up", "-d", "--wait", "--wait-timeout", "180", "catalog-service", timeout=210)
                        suite.wait("Gateway routing recovered under changed-address load", lambda: system.request(suite.gateway + "/api/v1/products")[0] == 200, seconds=60)
                        new_address = suite.compose("exec", "-T", "catalog-service", "hostname", "-i").stdout.strip().split()[0]
                        system.require(old_address != new_address, "Restart failed to exercise a changed downstream address")
                        report["restart"] = {"recovered": True, "addressChanged": True,
                                             "measurement": active.result(timeout=100)["name"]}
                    finally:
                        suite.execute([suite.docker, "rm", "-f", holder], check=False)
        with suite.scenario("k6 low-concurrency login and owned Cart"):
            load("login", "login", 1 if args.profile == "smoke" else 2, duration="30s", iterations=2 if args.profile == "smoke" else 0)
            load("cart", "cart", 1 if args.profile == "smoke" else 3, duration="30s", iterations=2 if args.profile == "smoke" else 0)
        with suite.scenario("separate distributed initialization warmup"):
            started = time.monotonic()
            warm_flow = suite.checkout(suite.buyer, product, "warmup")
            report["checkoutWarmupSeconds"] = round(time.monotonic() - started, 2)
        with suite.scenario("k6 distributed Checkout initialization"):
            load("checkout", "checkout", 1 if args.profile == "smoke" else 2, iterations=count)
        with suite.scenario("real outbox backlog drain and business invariants"):
            flows = [warm_flow]
            for request in planned:
                row = suite.rows("checkout", "SELECT id,order_id,payment_attempt_id FROM checkout.checkout_sessions WHERE idempotency_key=" + system.literal(request["key"]))[0]
                payment = suite.rows("payment", "SELECT stripe_payment_intent_id FROM payment.payment_attempts WHERE id=" + system.literal(row["payment_attempt_id"]))[0]
                flow = {"id": row["id"], "order": row["order_id"], "payment": row["payment_attempt_id"], "intent": payment["stripe_payment_intent_id"],
                        "cart": request["cartId"], "key": request["key"], "actor": suite.buyer, "product": product,
                        "event": "evt_system_" + uuid.uuid4().hex}
                flows.append(flow)
            suite.compose("stop", "checkout-service")
            for flow in flows:
                suite.webhook(flow)
            report["backlog"] = {"events": len(flows), "pendingAtRecovery": int(suite.sql("payment", "SELECT count(*) FROM payment.payment_outbox WHERE status='PENDING';"))}
            started = time.monotonic()
            suite.compose("up", "-d", "--wait", "--wait-timeout", "180", "checkout-service", timeout=210)
            suite.wait("bounded full pipeline drain", lambda: all(suite.sent(flow) for flow in flows), seconds=300, interval=2)
            report["backlog"]["drainSeconds"] = round(time.monotonic() - started, 2)
            suite.login(suite.buyer)
            suite.login(suite.admin)
            for flow in flows:
                suite.assert_completed(flow)
                system.require(len(suite.mail(flow)) == 1, "Missing/duplicate actual confirmation after load")
            stock = suite.api("/api/v1/inventory-items/" + product["id"], actor=suite.admin)
            system.require(stock["onHandQuantity"] == 1000 - len(flows) and stock["reservedQuantity"] == 0,
                           "Concurrent load violated exact stock conservation")
            report["database"] = {}
            for service in ["catalog", "inventory", "cart", "checkout", "order", "payment", "identity", "notification"]:
                report["database"][service] = suite.rows(service, "SELECT (SELECT count(*) FROM pg_stat_activity WHERE datname=current_database()) AS connections,deadlocks,temp_bytes FROM pg_stat_database WHERE datname=current_database()")
            report["catalogPlan"] = json.loads(suite.sql("catalog", "EXPLAIN (ANALYZE,BUFFERS,FORMAT JSON) SELECT id,name,slug,category_id,sku,description,price,currency,created_at,updated_at FROM catalog.products ORDER BY name,id LIMIT 20 OFFSET 0;"))
        with suite.scenario("monitoring and private logs after load"):
            suite.monitoring()
            logs = suite.log_privacy()
            system.require("_secret_system_fixture" not in logs, "Synthetic provider client secret appeared in logs")
        report["result"] = "SCENARIOS_PASSED"
    finally:
        stop.set()
        if sampler:
            sampler.join(timeout=50)
        report["resourceSamples"] = samples
        if report["result"] != "SCENARIOS_PASSED":
            report["result"] = "FAILED"
        output.write_text(json.dumps(report, indent=2) + "\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--profile", choices=["smoke", "load", "stress", "security"], default="smoke")
    parser.add_argument("--label", choices=["baseline", "final"], required=True)
    parser.add_argument("--pause-default-stack", action="store_true")
    args = parser.parse_args()
    system.OUTPUT.mkdir(parents=True, exist_ok=True)
    lock = system.OUTPUT / "running.lock"
    try:
        descriptor = os.open(lock, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    except FileExistsError:
        print("FAIL system/performance run already active; inspect its lock PID", flush=True)
        return 1
    with os.fdopen(descriptor, "w") as stream:
        stream.write(str(os.getpid()))
    suite = None
    code = 1
    try:
        suite = system.Suite(argparse.Namespace(cleanup=None, stripe=False, pause_default_stack=args.pause_default_stack))
        if args.profile == "security":
            from security_checks import verify
            verify(suite, args.label, system)
        else:
            characterize(suite, args)
        code = 0
    except system.Failure as failure:
        print("FAIL", str(failure), flush=True)
    except KeyboardInterrupt:
        print("FAIL interrupted; stopping only this run's load containers before cleanup", flush=True)
        code = 130
    except Exception as failure:
        print("FAIL operator boundary:", type(failure).__name__, "(private details withheld)", flush=True)
        for frame in traceback.extract_tb(failure.__traceback__):
            print("INFO frame", Path(frame.filename).name, frame.lineno, frame.name, flush=True)
    finally:
        try:
            if suite:
                try:
                    active = suite.execute([suite.docker, "ps", "-a", "--filter",
                                            "label=commercecore.performance=" + suite.run_id, "-q"]).stdout.split()
                    if active:
                        suite.execute([suite.docker, "rm", "-f", *active])
                        suite.compose("stop", *system.APPS)
                finally:
                    suite.finish()
        except Exception as failure:
            print("FAIL cleanup/restore:", type(failure).__name__, flush=True)
            code = 1
        finally:
            lock.unlink(missing_ok=True)
        if suite:
            suite.outcome = "PASSED" if code == 0 else "FAILED"
            suite.report()
            lifecycle = suite.directory / "result.json"
            state = json.loads(lifecycle.read_text())
            state.update({"mode": "security" if args.profile == "security" else "performance", "profile": args.profile, "label": args.label})
            lifecycle.write_text(json.dumps(state, indent=2) + "\n")
            for name in ["performance.json", "security.json"]:
                path = suite.directory / name
                if path.is_file():
                    report = json.loads(path.read_text())
                    if code != 0 or report["result"] != "FINDINGS":
                        report["result"] = suite.outcome
                    path.write_text(json.dumps(report, indent=2) + "\n")
            print("Result:", suite.directory, flush=True)
    return code


if __name__ == "__main__":
    sys.exit(main())
