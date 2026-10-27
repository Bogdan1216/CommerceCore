#!/usr/bin/env python3
"""Reduce one ignored local k6 report to comparable metrics, without HTTP data."""

import argparse
import json
from pathlib import Path
import re


def summarize(directory):
    report = json.loads((directory / "performance.json").read_text(encoding="utf-8"))
    analysis = {"runId": report["runId"], "label": report["label"], "result": report["result"],
                "sourceCommit": report["sourceCommit"], "tool": report["tool"], "profiles": [],
                "resourceWindow": "Original k6 summary write time minus its measured duration; Prometheus is scraped every 15 seconds."}
    for phase in report["scenarios"]:
        file = directory / phase["name"] / "summary.json"
        raw = json.loads(file.read_text(encoding="utf-8"))
        seconds = raw["state"]["testRunDurationMs"] / 1000
        end = file.stat().st_mtime
        samples = [sample for sample in report.get("resourceSamples", []) if end - seconds <= sample["time"] <= end]
        resources = {}
        for sample in samples:
            for series in sample.get("values", []):
                metric = series["metric"]
                application = metric.get("application")
                if not application:
                    continue
                value = float(series["value"][1])
                name = metric["__name__"]
                observed = resources.setdefault(application, {})
                if name != "jvm_memory_used_bytes":
                    observed[name] = max(value, observed.get(name, value))
            heaps = {}
            for series in sample.get("values", []):
                metric = series["metric"]
                if metric["__name__"] == "jvm_memory_used_bytes" and metric.get("area") == "heap":
                    application = metric.get("application")
                    heaps[application] = heaps.get(application, 0) + float(series["value"][1])
            for application, heap in heaps.items():
                observed = resources.setdefault(application, {})
                observed["heap_used_bytes"] = max(heap, observed.get("heap_used_bytes", 0))
            for container in sample.get("containers", []):
                observed = resources.setdefault(container["Name"], {})
                observed["docker_cpu_percent"] = max(float(container["CPUPerc"].rstrip("%")), observed.get("docker_cpu_percent", 0))
                observed["docker_memory_percent"] = max(float(container["MemPerc"].rstrip("%")), observed.get("docker_memory_percent", 0))
        metrics = phase["metrics"]
        latency = metrics["http_req_duration"]["values"]
        requests = metrics["http_reqs"]["values"]
        entry = {"name": phase["name"], "vus": phase["vus"], "seconds": round(seconds, 2),
                 "requests": requests["count"], "requestsPerSecond": round(requests["rate"], 2),
                 "errorPercent": round(metrics["http_req_failed"]["values"]["rate"] * 100, 4),
                 "p50Ms": round(latency["med"], 2), "p95Ms": round(latency["p(95)"], 2),
                 "p99Ms": round(latency["p(99)"], 2), "maxMs": round(latency["max"], 2),
                 "resourceSamples": len(samples), "resources": resources}
        analysis["profiles"].append(entry)
        print(f"{entry['name']}: VUs={entry['vus']} duration={entry['seconds']}s requests={entry['requests']} "
              f"RPS={entry['requestsPerSecond']} errors={entry['errorPercent']}% "
              f"p50/p95/p99={entry['p50Ms']}/{entry['p95Ms']}/{entry['p99Ms']}ms")
    for name in ["backlog", "database", "catalogPlan", "stressStopReason", "stressStoppedAtVus", "restart", "checkoutWarmupSeconds"]:
        if name in report:
            analysis[name] = report[name]
    (directory / "analysis.json").write_text(json.dumps(analysis, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run_id")
    args = parser.parse_args()
    if not re.fullmatch(r"[a-f0-9]{32}", args.run_id):
        parser.error("run_id must be the printed 32-character fixture UUID")
    summarize(Path(__file__).resolve().parents[2] / ".local/system-tests" / args.run_id)
