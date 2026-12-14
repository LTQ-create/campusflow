#!/usr/bin/env python3
"""
准备 CampusFlow JMeter 压测数据（黑马点评 Result 与路径规范）
"""

import argparse
import concurrent.futures
import csv
import json
import os
import sys
import urllib.error
import urllib.request


def http_json(base_url, method, path, payload=None, token=None, timeout=10):
    url = base_url.rstrip("/") + path
    headers = {"Content-Type": "application/json"}
    if token:
        headers["authorization"] = token
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        body = e.read().decode("utf-8", errors="replace")
        try:
            return e.code, json.loads(body)
        except json.JSONDecodeError:
            return e.code, {"success": False, "errorMsg": body}


def register_or_login_user(base_url, idx, password):
    username = f"bench_stu_{idx:04d}"
    reg_payload = {
        "username": username,
        "password": password,
        "realName": f"压测学生{idx:04d}",
        "role": "STUDENT",
        "college": "CS",
    }
    status, body = http_json(base_url, "POST", "/user/register", reg_payload)
    if status == 200 and body.get("success") is True and body.get("data"):
        return body["data"]

    login_payload = {"username": username, "password": password}
    status, body = http_json(base_url, "POST", "/user/login", login_payload)
    if status == 200 and body.get("success") is True and body.get("data"):
        return body["data"]

    raise RuntimeError(f"Failed to register/login {username}: status={status}, body={body}")


def main():
    parser = argparse.ArgumentParser(description="Prepare CampusFlow JMeter benchmark data")
    parser.add_argument("--base-url", default="http://localhost:8080", help="CampusFlow base URL")
    parser.add_argument("--activity-id", type=int, default=1, help="Target activity ID (default 1)")
    parser.add_argument("--user-count", type=int, default=1200, help="Unique benchmark user count")
    parser.add_argument("--dup-count", type=int, default=300, help="Intentional duplicate rows for anti-dup test")
    parser.add_argument("--password", default="Campus@123", help="Seed/test user password")
    parser.add_argument("--out-dir", default="benchmark/data", help="Output CSV directory")
    parser.add_argument("--workers", type=int, default=20, help="Concurrent registration workers")
    args = parser.parse_args()

    status, admin_resp = http_json(
        args.base_url,
        "POST",
        "/user/login",
        {"username": "admin", "password": args.password},
    )
    if status != 200 or admin_resp.get("success") is not True:
        print(f"[ERROR] Admin login failed: status={status}, resp={admin_resp}", file=sys.stderr)
        sys.exit(1)
    admin_token = admin_resp["data"]

    status, warmup_resp = http_json(
        args.base_url,
        "POST",
        f"/admin/activity/{args.activity_id}/warmup",
        token=admin_token,
    )
    if status != 200 or warmup_resp.get("success") is not True:
        print(f"[ERROR] Warmup failed: status={status}, resp={warmup_resp}", file=sys.stderr)
        sys.exit(1)

    http_json(args.base_url, "POST", "/metrics/cache/reset", token=admin_token)

    tokens = [None] * args.user_count
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.workers) as executor:
        future_map = {
            executor.submit(register_or_login_user, args.base_url, i + 1, args.password): i
            for i in range(args.user_count)
        }
        for future in concurrent.futures.as_completed(future_map):
            idx = future_map[future]
            tokens[idx] = future.result()

    os.makedirs(args.out_dir, exist_ok=True)
    enroll_csv_path = os.path.join(args.out_dir, "enroll_users.csv")
    with open(enroll_csv_path, "w", newline="", encoding="utf-8") as f:
        writer = csv.writer(f)
        writer.writerow(["token", "activityId"])
        for token in tokens:
            writer.writerow([token, args.activity_id])
        for i in range(min(args.dup_count, len(tokens))):
            writer.writerow([tokens[i], args.activity_id])

    hotspot_csv_path = os.path.join(args.out_dir, "hotspot_ids.csv")
    with open(hotspot_csv_path, "w", newline="", encoding="utf-8") as f:
        writer = csv.writer(f)
        writer.writerow(["activityId"])
        for _ in range(190):
            writer.writerow([args.activity_id])
        for missing_id in range(999901, 999911):
            writer.writerow([missing_id])

    print(
        f"[OK] Prepared {args.user_count} unique users (+{min(args.dup_count, len(tokens))} duplicates) "
        f"-> {enroll_csv_path}, hotspot IDs -> {hotspot_csv_path}"
    )


if __name__ == "__main__":
    main()
