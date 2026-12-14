#!/usr/bin/env python3
"""
CampusFlow 本地全链路自动化测试与 500 并发压测验证脚本：
1. 认证与鉴权测试（验证码发送、登录、/user/me、未登录拦截、普通学生禁止访问 /admin）
2. 资格拦截与候补递补闭环（黑名单拦截、5人活动抢光、FIFO候补入队、取消自动递补、审计日志与双端对账）
3. 热点缓存与空值防穿透测试（2000 次热点 + 100 次穿透查询，验证缓存命中率 >= 94%）
4. 500 并发高并发抢名额压测（1200 唯一用户 + 300 重复请求争抢 1000 名额，验证零超卖、零重报、100% 一致）
"""

import argparse
import concurrent.futures
import json
import math
import sys
import time
import urllib.error
import urllib.request


def req_json(base_url, method, path, payload=None, token=None, timeout=15):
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
        raw = e.read().decode("utf-8", errors="replace")
        try:
            return e.code, json.loads(raw)
        except json.JSONDecodeError:
            return e.code, {"success": False, "errorMsg": raw}


def login(base_url, username, password):
    st, body = req_json(base_url, "POST", "/user/login", {"username": username, "password": password})
    assert st == 200 and body.get("success") is True and body.get("data"), f"Login failed for {username}: {st} {body}"
    return body["data"]


def register_or_login(base_url, username, real_name, role="STUDENT", college="CS", password="Password123!"):
    st, body = req_json(
        base_url,
        "POST",
        "/user/register",
        {
            "username": username,
            "password": password,
            "realName": real_name,
            "role": role,
            "college": college,
        },
    )
    if st == 200 and body.get("success") is True and body.get("data"):
        return body["data"]
    return login(base_url, username, password)


def wait_consistent(base_url, activity_id, timeout=30):
    deadline = time.time() + timeout
    last = None
    while time.time() <= deadline:
        _, body = req_json(base_url, "GET", f"/metrics/activity/{activity_id}/consistency")
        last = body.get("data")
        if last and last.get("consistent") is True:
            return last
        time.sleep(0.5)
    raise AssertionError(f"Activity {activity_id} did not converge to consistent state within {timeout}s: {last}")


def test_auth_and_permissions(base_url):
    print("==> [Test 1] Auth, Code Login & RBAC Interceptor...")
    # Unauthenticated /user/me -> 401
    st, body = req_json(base_url, "GET", "/user/me")
    assert st == 401 and body.get("success") is False, f"Expected 401, got {st} {body}"

    # Send code + login with code
    st, code_resp = req_json(base_url, "POST", "/user/code?username=stu_li")
    assert st == 200 and code_resp.get("success") is True, f"Send code failed: {code_resp}"
    code = code_resp["data"]
    st, login_resp = req_json(base_url, "POST", "/user/login", {"username": "stu_li", "code": code})
    assert st == 200 and login_resp.get("success") is True, f"Code login failed: {login_resp}"
    stu_token = login_resp["data"]

    st, me_resp = req_json(base_url, "GET", "/user/me", token=stu_token)
    assert st == 200 and me_resp["data"]["username"] == "stu_li", f"/user/me failed: {me_resp}"

    # Student accessing /admin/** -> 403
    st, admin_resp = req_json(base_url, "POST", "/admin/activity/1/warmup", token=stu_token)
    assert st == 403 and admin_resp.get("success") is False, f"Expected 403 for student admin call, got {st} {admin_resp}"

    # Logout invalidates token -> /user/me 401
    st, _ = req_json(base_url, "POST", "/user/logout", token=stu_token)
    assert st == 200
    st, _ = req_json(base_url, "GET", "/user/me", token=stu_token)
    assert st == 401, "Expected 401 after logout"
    print("    [PASS] Auth, Code Login, Logout & RBAC verified.")


def test_waitlist_and_auto_promote(base_url):
    print("==> [Test 2] Blacklist, Limited Stock, Waitlist FIFO & Cancel Auto-Promote (Activity 2)...")
    admin_token = login(base_url, "admin", "Campus@123")
    req_json(base_url, "POST", "/admin/activity/2/warmup", token=admin_token)

    # Seeded blocked student stu_blocked (id=5) is blacklisted on activity 2
    blocked_token = login(base_url, "stu_blocked", "Campus@123")
    st, resp = req_json(base_url, "POST", "/registration/enroll/2", token=blocked_token)
    assert st == 200 and resp.get("success") is False and "黑名单" in resp.get("errorMsg", ""), f"Expected blacklist block, got {resp}"

    # 7 fresh students compete on 5-stock activity 2
    run_tag = int(time.time())
    tokens = [
        register_or_login(base_url, f"wl_stu_{run_tag}_{i}", f"候补学生{i}", "STUDENT", "CS")
        for i in range(7)
    ]

    # First 5 enroll
    first_reg_id = None
    for i in range(5):
        st, r = req_json(base_url, "POST", "/registration/enroll/2", token=tokens[i])
        assert st == 200 and r.get("success") is True, f"Student {i} enroll failed: {r}"
        if i == 0:
            first_reg_id = r["data"]["registrationId"]

    # Duplicate enroll fails
    st, dup_r = req_json(base_url, "POST", "/registration/enroll/2", token=tokens[0])
    assert st == 200 and dup_r.get("success") is False and "重复" in dup_r.get("errorMsg", ""), f"Expected dup error: {dup_r}"

    # 6th fails direct enroll -> joins waitlist rank 1; 7th joins waitlist rank 2
    st, sold = req_json(base_url, "POST", "/registration/enroll/2", token=tokens[5])
    assert st == 200 and sold.get("success") is False, f"Expected sold out: {sold}"

    st, wl1 = req_json(base_url, "POST", "/registration/waitlist/2", token=tokens[5])
    assert st == 200 and wl1.get("success") is True and wl1["data"]["rank"] == 1, f"Expected rank 1: {wl1}"
    st, wl2 = req_json(base_url, "POST", "/registration/waitlist/2", token=tokens[6])
    assert st == 200 and wl2.get("success") is True and wl2["data"]["rank"] == 2, f"Expected rank 2: {wl2}"

    # Student 0 cancels -> student 5 auto-promoted to ENROLLED, student 6 moves to rank 1
    st, cancel_r = req_json(base_url, "POST", "/registration/cancel/2", token=tokens[0])
    assert st == 200 and cancel_r.get("success") is True and cancel_r["data"]["action"] == "CANCELLED_PROMOTE_TRIGGERED", f"Cancel failed: {cancel_r}"

    report = wait_consistent(base_url, 2, timeout=20)
    assert report["mysqlEnrolledCount"] == 5 and report["mysqlWaitlistedCount"] == 1, f"Unexpected counts: {report}"

    # Verify student 5 is ENROLLED via WAITLIST_PROMOTED
    st, my_r = req_json(base_url, "GET", "/registration/my", token=tokens[5])
    assert st == 200 and my_r.get("success") is True
    act2_recs = [x for x in my_r["data"] if x["activityId"] == 2]
    assert act2_recs and act2_recs[0]["status"] == "ENROLLED" and act2_recs[0]["source"] == "WAITLIST_PROMOTED", f"Expected promoted: {act2_recs}"

    # Verify student 6 is now rank 1
    st, pos_r = req_json(base_url, "GET", "/registration/waitlist/2/position", token=tokens[6])
    assert st == 200 and pos_r["data"]["inWaitlist"] is True and pos_r["data"]["rank"] == 1, f"Expected rank 1: {pos_r}"

    # Verify state transition logs on student 0
    st, logs_r = req_json(base_url, "GET", f"/registration/{first_reg_id}/logs", token=tokens[0])
    assert st == 200 and len(logs_r["data"]) >= 2, f"Expected >=2 state logs, got {logs_r}"
    print("    [PASS] Blacklist, FIFO waitlist, auto-promote, state logs & dual consistency verified.")


def test_cache_hotspot_and_penetration(base_url):
    print("==> [Test 3] Hotspot Cache & Null-Penetration Stress (200 threads, 4000 requests)...")
    admin_token = login(base_url, "admin", "Campus@123")
    req_json(base_url, "POST", "/admin/activity/1/warmup", token=admin_token)
    req_json(base_url, "POST", "/metrics/cache/reset", token=admin_token)

    paths = ["/activity/1"] * 3800 + [f"/activity/{999900 + (i % 10)}" for i in range(200)]

    def hit(path):
        st, _ = req_json(base_url, "GET", path)
        return st == 200

    with concurrent.futures.ThreadPoolExecutor(max_workers=200) as pool:
        results = list(pool.map(hit, paths))
    assert all(results), "Some cache hotspot requests failed HTTP 200"

    _, metrics_body = req_json(base_url, "GET", "/metrics/cache")
    stats = metrics_body["data"]
    print(f"    Cache Metrics: {json.dumps(stats, ensure_ascii=False)}")
    assert stats["hitRatePercent"] >= 94.0, f"Cache hit rate below 94%: {stats}"
    print(f"    [PASS] Cache hitRatePercent={stats['hitRatePercent']}% (>= 94%).")
    return stats


def test_500_concurrency_enroll(base_url):
    print("==> [Test 4] 500-Concurrency Enrollment Stress (1200 users + 300 duplicates -> 1000 stock)...")
    admin_token = login(base_url, "admin", "Campus@123")
    req_json(base_url, "POST", "/admin/activity/1/warmup", token=admin_token)

    run_tag = int(time.time())
    with concurrent.futures.ThreadPoolExecutor(max_workers=40) as reg_pool:
        tokens = list(reg_pool.map(
            lambda i: register_or_login(base_url, f"stress_{run_tag}_{i:04d}", f"压测同学{i}", "STUDENT", "CS"),
            range(1200)
        ))
    requests_tokens = tokens + tokens[:300]  # 1500 total requests (300 intentional duplicates)

    def do_enroll(tok):
        t0 = time.perf_counter()
        st, body = req_json(base_url, "POST", "/registration/enroll/1", token=tok)
        elapsed_ms = (time.perf_counter() - t0) * 1000.0
        return st, body.get("success"), body.get("errorMsg"), elapsed_ms

    wall_start = time.perf_counter()
    with concurrent.futures.ThreadPoolExecutor(max_workers=500) as pool:
        outcomes = list(pool.map(do_enroll, requests_tokens))
    wall_sec = time.perf_counter() - wall_start

    http_errors = sum(1 for st, _, _, _ in outcomes if st != 200)
    success_cnt = sum(1 for _, ok, _, _ in outcomes if ok is True)
    sold_out_cnt = sum(1 for _, ok, msg, _ in outcomes if ok is False and msg == "名额已抢光")
    dup_cnt = sum(1 for _, ok, msg, _ in outcomes if ok is False and msg == "不能重复报名")
    latencies = sorted(lat for _, _, _, lat in outcomes)
    p95 = latencies[int(math.floor((len(latencies) - 1) * 0.95))]
    qps = len(outcomes) / max(0.001, wall_sec)

    assert http_errors == 0, f"Unexpected HTTP errors: {http_errors}"
    assert success_cnt == 1000, f"Expected exactly 1000 enrolled, got {success_cnt}"

    report = wait_consistent(base_url, 1, timeout=30)
    print(f"    Stress Summary: total=1500, success={success_cnt}, soldOut={sold_out_cnt}, dupRejected={dup_cnt}, "
          f"wallSec={wall_sec:.2f}s, QPS={qps:.1f}, P95={p95:.2f}ms")
    print(f"    Consistency Report: {json.dumps(report, ensure_ascii=False)}")

    assert report["consistent"] is True
    assert report["redisStock"] == 0 and report["mysqlRemainingStock"] == 0
    assert report["redisEnrolledCount"] == 1000 and report["mysqlEnrolledCount"] == 1000
    assert report["mysqlDuplicateEnrolledUsers"] == 0
    print("    [PASS] 500-concurrency zero oversell, zero duplicate, 100% Redis-MySQL consistent.")


def main():
    parser = argparse.ArgumentParser(description="CampusFlow Live E2E & 500-Concurrency Suite")
    parser.add_argument("--base-url", default="http://localhost:8080")
    args = parser.parse_args()

    test_auth_and_permissions(args.base_url)
    test_waitlist_and_auto_promote(args.base_url)
    test_cache_hotspot_and_penetration(args.base_url)
    test_500_concurrency_enroll(args.base_url)
    print("\nALL LIVE E2E & 500-CONCURRENCY TESTS PASSED!")


if __name__ == "__main__":
    main()
