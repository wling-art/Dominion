#!/usr/bin/env bash
#
# Packet UI E2E Test Runner
# Runs headless client tests against 7 NMS versions
#
# Usage:
#   ./scripts/run-e2e-tests.sh [--host HOST] [--port PORT_BASE]
#
# Prerequisites:
#   - 7 Paper server jars downloaded (see download-servers.sh)
#   - Dominion plugin built: ./gradlew shadowJar
#   - Bot account whitelisted on each server
#
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_DIR="$(dirname "$SCRIPT_DIR")"
RESULTS_DIR="$PROJECT_DIR/build/e2e-results"
TIMESTAMP=$(date +%Y%m%d_%H%M%S)

# Configuration
HOST="${HOST:-localhost}"
PORT_BASE="${PORT_BASE:-25565}"
SERVER_DIR="${SERVER_DIR:-$PROJECT_DIR/build/test-servers}"
E2E_JAR="$PROJECT_DIR/build/libs/Dominion-e2e-test.jar"
PLUGIN_JAR=$(find "$PROJECT_DIR/build/libs" -name "Dominion-*-lite.jar" | head -1)
EULA_ACCEPTED=false

# Version list
VERSIONS=("1.20.1" "1.21" "1.21.4" "1.21.6" "1.21.8" "1.21.9" "26.x")

# Parse args
while [[ $# -gt 0 ]]; do
    case $1 in
        --host) HOST="$2"; shift 2 ;;
        --port) PORT_BASE="$2"; shift 2 ;;
        *) echo "Unknown option: $1"; exit 1 ;;
    esac
done

mkdir -p "$RESULTS_DIR"

echo "=========================================="
echo "  Packet UI E2E Test Suite"
echo "=========================================="
echo "  Host: $HOST"
echo "  Port base: $PORT_BASE"
echo "  Plugin JAR: $PLUGIN_JAR"
echo "  Results: $RESULTS_DIR"
echo "=========================================="
echo ""

# Check prerequisites
if [[ ! -f "$PLUGIN_JAR" ]]; then
    echo "ERROR: Plugin JAR not found. Run './gradlew shadowJar' first."
    exit 1
fi

if [[ ! -f "$E2E_JAR" ]]; then
    echo "ERROR: E2E test JAR not found. Run './gradlew e2eTestJar' first."
    exit 1
fi

# Track results
declare -A RESULTS
TOTAL_PASS=0
TOTAL_FAIL=0

run_test_for_version() {
    local version="$1"
    local port="$2"
    local server_dir="$SERVER_DIR/$version"
    local result_file="$RESULTS_DIR/${version}_${TIMESTAMP}.log"

    echo "--- Testing version $version (port $port) ---"

    # Start server
    if [[ -f "$server_dir/start.sh" ]]; then
        echo "  Starting server..."
        cd "$server_dir"
        bash start.sh &
        local server_pid=$!

        # Wait for server to be ready
        echo "  Waiting for server to be ready..."
        local timeout=120
        local elapsed=0
        while [[ $elapsed -lt $timeout ]]; do
            if [[ -f "$server_dir/logs/latest.log" ]]; then
                if grep -q "Done" "$server_dir/logs/latest.log" 2>/dev/null; then
                    echo "  Server ready (${elapsed}s)"
                    break
                fi
            fi
            sleep 2
            elapsed=$((elapsed + 2))
        done

        if [[ $elapsed -ge $timeout ]]; then
            echo "  [FAIL] Server startup timeout for $version"
            RESULTS["$version"]="TIMEOUT"
            TOTAL_FAIL=$((TOTAL_FAIL + 1))
            kill $server_pid 2>/dev/null || true
            return
        fi

        # Run E2E test
        echo "  Running E2E test..."
        java -cp "$E2E_JAR" cn.lunadeer.dominion.e2e.PacketUIE2ETest \
            --host "$HOST" --port "$port" --username "E2ETestBot_${version}" \
            2>&1 | tee "$result_file"

        # Check exit code
        if [[ ${PIPESTATUS[0]} -eq 0 ]]; then
            echo "  [PASS] Version $version"
            RESULTS["$version"]="PASS"
            TOTAL_PASS=$((TOTAL_PASS + 1))
        else
            echo "  [FAIL] Version $version"
            RESULTS["$version"]="FAIL"
            TOTAL_FAIL=$((TOTAL_FAIL + 1))
        fi

        # Check for "invalid container" in server logs
        if grep -qi "invalid container" "$server_dir/logs/latest.log" 2>/dev/null; then
            echo "  [WARN] 'invalid container' found in server logs for $version"
            RESULTS["$version"]="FAIL_INVALID_CONTAINER"
            TOTAL_FAIL=$((TOTAL_FAIL + 1))
        fi

        # Stop server
        echo "  Stopping server..."
        kill $server_pid 2>/dev/null || true
        wait $server_pid 2>/dev/null || true
    else
        echo "  [SKIP] Server not configured for $version at $server_dir"
        RESULTS["$version"]="SKIP"
    fi

    echo ""
}

# Run tests for each version
for i in "${!VERSIONS[@]}"; do
    version="${VERSIONS[$i]}"
    port=$((PORT_BASE + i))
    run_test_for_version "$version" "$port"
done

# Print summary
echo ""
echo "=========================================="
echo "  E2E Test Summary"
echo "=========================================="
for version in "${VERSIONS[@]}"; do
    result="${RESULTS[$version]:-N/A}"
    printf "  %-10s %s\n" "$version" "$result"
done
echo "------------------------------------------"
echo "  Passed: $TOTAL_PASS | Failed: $TOTAL_FAIL"
echo "=========================================="

# Write summary to file
{
    echo "E2E Test Results - $TIMESTAMP"
    echo "Versions tested: ${#VERSIONS[@]}"
    for version in "${VERSIONS[@]}"; do
        echo "  $version: ${RESULTS[$version]:-N/A}"
    done
    echo "Passed: $TOTAL_PASS / ${#VERSIONS[@]}"
} > "$RESULTS_DIR/summary_${TIMESTAMP}.txt"

if [[ $TOTAL_FAIL -gt 0 ]]; then
    exit 1
fi
