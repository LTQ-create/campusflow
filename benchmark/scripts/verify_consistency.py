#!/usr/bin/env python3
"""
CampusFlow 压测后数据一致性与性能指标核验脚本
"""

import argparse
import csv
import json
import math
import sys
import time
import urllib.error
import urllib.request


def get_json(url, timeout=10):
    req = urllib.request.Request(url, method="GET")
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def percentile(sorted_values, pct):
    if not sorted_values:
        return 0.0
    k = (len(sorted_values) - 1) * pct
    f = math.floor(k)
    c = math.ceil(k)
    if f == c:
        return float(sorted_values[int(k)])
    return sorted_values[f] * (c - k) + sorted_values[c] * (k - f)


def parse_jtl(jtl_path):
    latencies = []
    min_ts = None
    max_end = None
    error_count = 0
    total = 0

    with open(jtl_path, "r", encoding="utf-8") as f:
        reader = csv.DictReader(f)
        for row in reader:
            total += 1
            elapsed = int(row.get("elapsed", "0"))
            ts = int(row.get("timeStamp", "0"))
            success = str(row.get("success", "true")).lower() == "true"
            if not success:
                error_count += 1
            latencies.append(elapsed)
            if min_ts is None or ts < min_ts:
                min_ts = ts
            end_ts = ts + elapsed
            if max_end is None or end_ts > max_end:
                max_end = end_ts

    latencies.sort()
    duration_sec = max(0.001, ((max_end or 0) - (min_ts or 0)) / 1000.0)
    qps = total / duration_sec
    avg_ms = sum(latencies) / total if total else 0.0
    return {
        "totalRequests": total,
        "errorCount": error_count,
        "durationSec": round(duration_sec, 2),
        "qps": round(qps, 2),
        "avgMs": round(avg_ms, 2),
        "p95Ms": round(percentile(latencies, 0.95), 2),
        "p99Ms": round(percentile(latencies, 0.99), 2),
    }


def main():
    parser = argparse.ArgumentParser(description="Verify CampusFlow benchmark consistency and metrics")
    parser.add_argument("--base-url", default="http://localhost:8080", help="CampusFlow base URL")
    parser.add_argument("--activity-id", type=int, default=1, help="Activity ID to verify")
    parser.add_argument("--timeout", type=int, default=30, help="Max seconds to wait for Stream drain")
    parser.add_argument("--jtl", default="", help="Optional JMeter JTL result file path")
    args = parser.parse_args()

    consistency_url = f"{args.base_url.rstrip('/')}/metrics/activity/{args.activity_id}/consistency"
    cache_url = f"{args.base_url.rstrip('/')}/metrics/cache"

    deadline = time.time() + args.timeout
    report = None
    while time.time() <= deadline:
        try:
            resp = get_json(consistency_url)
            report = resp.get("data", {})
            if report and report.get("consistent") is True:
                break
        except (urllib.error.URLError, urllib.error.HTTPError) as e:
            print(f"[WAIT] Consistency endpoint error: {e}")
        time.sleep(1)

    if not report:
        print("[FAIL] Failed to fetch consistency report.", file=sys.stderr)
        sys.exit(1)

    cache_resp = get_json(cache_url)
    cache_stats = cache_resp.get("data", {})

    print("=== CampusFlow Consistency Report ===")
    print(json.dumps(report, indent=2, ensure_ascii=False))
    print("=== CampusFlow Cache Metrics ===")
    print(json.dumps(cache_stats, indent=2, ensure_ascii=False))

    if args.jtl:
        jtl_stats = parse_jtl(args.jtl)
        print("=== JMeter JTL Summary ===")
        print(json.dumps(jtl_stats, indent=2, ensure_ascii=False))

    no_oversell = report.get("redisStock", -1) >= 0 and report.get("mysqlRemainingStock", -1) >= 0
    no_dup = report.get("mysqlDuplicateEnrolledUsers", -1) == 0
    consistent = report.get("consistent") is True

    if consistent and no_oversell and no_dup:
        print("[PASS] Zero oversell, zero duplicate enrollment, Redis & MySQL are 100% consistent.")
        sys.exit(0)

    print("[FAIL] Consistency check failed!", file=sys.stderr)
    sys.exit(1)


if __name__ == "__main__":
    main()
