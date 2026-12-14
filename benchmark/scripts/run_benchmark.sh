#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
cd "${PROJECT_ROOT}"

HOST="${CAMPUSFLOW_HOST:-localhost}"
PORT="${CAMPUSFLOW_PORT:-8080}"
BASE_URL="http://${HOST}:${PORT}"
ACTIVITY_ID="${CAMPUSFLOW_ACTIVITY_ID:-1}"
RESULTS_DIR="${PROJECT_ROOT}/benchmark/results"
mkdir -p "${RESULTS_DIR}"

if ! command -v python3 >/dev/null 2>&1; then
  echo "[ERROR] python3 is required." >&2
  exit 1
fi

if ! command -v jmeter >/dev/null 2>&1; then
  echo "[ERROR] jmeter CLI not found in PATH. Install via: brew install jmeter" >&2
  exit 1
fi

echo "==> Step 1: Preparing benchmark users and warming up activity ${ACTIVITY_ID}..."
python3 "${SCRIPT_DIR}/prepare_benchmark_data.py" \
  --base-url "${BASE_URL}" \
  --activity-id "${ACTIVITY_ID}"

ENROLL_JTL="${RESULTS_DIR}/enroll_stress_$(date +%Y%m%d_%H%M%S).jtl"
HOTSPOT_JTL="${RESULTS_DIR}/cache_hotspot_$(date +%Y%m%d_%H%M%S).jtl"

echo "==> Step 2: Running 500-concurrency enrollment stress test..."
jmeter -n \
  -t "${PROJECT_ROOT}/benchmark/jmeter/campusflow-enroll-stress.jmx" \
  -Jhost="${HOST}" \
  -Jport="${PORT}" \
  -Jthreads=500 \
  -Jrampup=5 \
  -Jloops=3 \
  -JcsvFile="${PROJECT_ROOT}/benchmark/data/enroll_users.csv" \
  -l "${ENROLL_JTL}"

echo "==> Step 3: Running hotspot cache & penetration stress test..."
jmeter -n \
  -t "${PROJECT_ROOT}/benchmark/jmeter/campusflow-cache-hotspot.jmx" \
  -Jhost="${HOST}" \
  -Jport="${PORT}" \
  -Jthreads=200 \
  -Jrampup=3 \
  -Jloops=50 \
  -JcsvFile="${PROJECT_ROOT}/benchmark/data/hotspot_ids.csv" \
  -l "${HOTSPOT_JTL}"

echo "==> Step 4: Verifying Redis-MySQL consistency and cache hit rate..."
python3 "${SCRIPT_DIR}/verify_consistency.py" \
  --base-url "${BASE_URL}" \
  --activity-id "${ACTIVITY_ID}" \
  --timeout 30 \
  --jtl "${ENROLL_JTL}"
