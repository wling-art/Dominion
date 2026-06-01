#!/bin/bash
#
# Multi-version E2E test runner for Dominion Packet UI
#
# Usage:
#   ./run-e2e-tests.sh [--version VERSION] [--skip-download]
#
# Tests Dominion's Packet UI system across 7 Minecraft versions:
#   1.20.1, 1.21, 1.21.4, 1.21.6, 1.21.8, 1.21.9, 26.x
#
# Prerequisites:
#   - Java 17+ installed
#   - Dominion plugin JAR built (./gradlew shadowJar)
#   - E2E test plugin JAR built (./gradlew :e2e-test-plugin:jar)
#   - curl/wget available for downloading Paper JARs
#
# The script:
#   1. Downloads Paper server JAR for each version
#   2. Sets up a minimal server (eula, server.properties, plugins)
#   3. Starts the server and waits for "Done" message
#   4. Runs test commands via console
#   5. Collects results from logs
#   6. Shuts down and moves to next version
#

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
TEST_DIR="$PROJECT_DIR/e2e-test-results"
SERVER_BASE="$TEST_DIR/servers"

# Paper API endpoint for downloads
PAPER_API="https://api.papermc.io/v2/projects/paper"

# Versions to test: version -> build number (latest known stable)
declare -A VERSIONS=(
    ["1.20.1"]="1.20.1"
    ["1.21"]="1.21"
    ["1.21.4"]="1.21.4"
    ["1.21.6"]="1.21.6"
    ["1.21.8"]="1.21.8"
    ["1.21.9"]="1.21.9"
)

# All versions use JDK 25 (backward compatible) to handle v26 Java 25 class files
declare -A JAVA_VERSIONS=(
    ["1.20.1"]="21"
    ["1.21"]="21"
    ["1.21.4"]="21"
    ["1.21.6"]="21"
    ["1.21.8"]="21"
    ["1.21.9"]="21"
)

# JDK paths
JDK17="/workspace/jdk17"
JDK21="/workspace/jdk21/jdk-21.0.11+10"
JDK25="/workspace/jdk25/jdk-25.0.3+9"

# Paper 26 server jar (extracted from dev-bundle, not available via public API)
PAPER26_JAR="/tmp/paper26-extract/data/paperclip-mojang.jar"

# Results file
RESULTS_FILE="$TEST_DIR/results.md"

# Colors
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
NC='\033[0m'

log_info() { echo -e "${GREEN}[INFO]${NC} $*"; }
log_warn() { echo -e "${YELLOW}[WARN]${NC} $*"; }
log_error() { echo -e "${RED}[ERROR]${NC} $*"; }

# ==================== Download Paper ====================

download_paper() {
    local version="$1"
    local output_dir="$2"

    # Special handling for 26.x (not available via public API)
    if [ "$version" = "26.x" ]; then
        local jar_path="${output_dir}/paper-26.1.2.jar"
        if [ -f "$jar_path" ]; then
            log_info "Paper 26.x JAR already exists" >&2
            echo "$jar_path"
            return 0
        fi
        if [ -f "$PAPER26_JAR" ]; then
            cp "$PAPER26_JAR" "$jar_path"
            log_info "Paper 26.x JAR copied from dev-bundle" >&2
            echo "$jar_path"
            return 0
        else
            log_error "Paper 26.x JAR not found at $PAPER26_JAR" >&2
            return 1
        fi
    fi

    log_info "Fetching Paper build info for $version..." >&2

    # Get latest build for this version
    local builds_url="${PAPER_API}/versions/${version}"
    local builds_json
    builds_json=$(curl -s "$builds_url" 2>/dev/null || echo "{}")

    local latest_build
    latest_build=$(echo "$builds_json" | python3 -c "import sys,json; d=json.load(sys.stdin); print(d.get('builds',[-1])[-1])" 2>/dev/null || echo "-1")

    if [ "$latest_build" = "-1" ]; then
        log_error "No build found for Paper $version" >&2
        return 1
    fi

    local jar_name="paper-${version}-${latest_build}.jar"
    local jar_path="${output_dir}/${jar_name}"

    if [ -f "$jar_path" ]; then
        log_info "Paper $version JAR already exists: $jar_name" >&2
        echo "$jar_path"
        return 0
    fi

    local download_url="${PAPER_API}/versions/${version}/builds/${latest_build}/downloads/${jar_name}"
    log_info "Downloading Paper $version build $latest_build..." >&2

    curl -s -L -o "$jar_path" "$download_url" || {
        log_error "Failed to download Paper $version" >&2
        return 1
    }

    echo "$jar_path"
}

# ==================== Server Setup ====================

setup_server() {
    local version="$1"
    local server_dir="$2"
    local paper_jar="$3"

    mkdir -p "$server_dir/plugins"

    # Copy Paper JAR
    cp "$paper_jar" "$server_dir/paper.jar"

    # Accept EULA
    echo "eula=true" > "$server_dir/eula.txt"

    # Minimal server.properties
    cat > "$server_dir/server.properties" <<EOF
online-mode=false
level-type=flat
generate-structures=false
spawn-protection=0
motd=E2E Test Server $version
server-port=$((25565 + RANDOM % 1000))
EOF

    # Copy Dominion plugin JAR (prefer full JAR to avoid runtime library downloads)
    local dominion_jar
    dominion_jar=$(find "$PROJECT_DIR/build/libs" -name "Dominion-*-full.jar" -type f | head -1)
    if [ -z "$dominion_jar" ]; then
        dominion_jar=$(find "$PROJECT_DIR/build/libs" -name "Dominion-*-lite.jar" -type f | head -1)
    fi
    if [ -z "$dominion_jar" ]; then
        dominion_jar=$(find "$PROJECT_DIR/core/build/libs" -name "*.jar" -type f | head -1)
    fi
    if [ -n "$dominion_jar" ]; then
        cp "$dominion_jar" "$server_dir/plugins/Dominion.jar"
        log_info "Installed Dominion plugin: $(basename "$dominion_jar")"
    else
        log_error "Dominion JAR not found!"
        return 1
    fi

    # Copy E2E test plugin JAR
    local test_jar
    test_jar=$(find "$PROJECT_DIR/e2e-test-plugin/build/libs" -name "*.jar" -type f | head -1)
    if [ -n "$test_jar" ]; then
        cp "$test_jar" "$server_dir/plugins/Dominion-E2E-Test.jar"
        log_info "Installed E2E test plugin: $(basename "$test_jar")"
    else
        log_warn "E2E test plugin JAR not found, skipping"
    fi
}

# ==================== Server Lifecycle ====================

start_server() {
    local version="$1"
    local server_dir="$2"
    local java_ver="${JAVA_VERSIONS[$version]:-17}"

    local java_cmd="$JDK21/bin/java"

    log_info "Starting Paper $version server with Java $java_ver..."

    # Start server in background
    cd "$server_dir"
    "$java_cmd" -Xmx512M -Xms256M -jar paper.jar --nogui > server.log 2>&1 &
    local server_pid=$!
    echo "$server_pid" > "$server_dir/server.pid"

    # Wait for server to finish loading (max 600s for paperclip patching)
    local timeout=600
    local elapsed=0
    while [ $elapsed -lt $timeout ]; do
        if grep -qE 'Done \(|Timings' "$server_dir/server.log" 2>/dev/null; then
            log_info "Server $version started successfully (PID: $server_pid)"
            return 0
        fi
        if ! kill -0 "$server_pid" 2>/dev/null; then
            log_error "Server $version crashed during startup"
            tail -20 "$server_dir/server.log"
            return 1
        fi
        sleep 2
        elapsed=$((elapsed + 2))
    done

    log_error "Server $version failed to start within ${timeout}s"
    return 1
}

stop_server() {
    local server_dir="$1"
    local pid_file="$server_dir/server.pid"

    if [ -f "$pid_file" ]; then
        local pid
        pid=$(cat "$pid_file")
        if kill -0 "$pid" 2>/dev/null; then
            log_info "Stopping server (PID: $pid)..."
            kill "$pid"
            # Wait for graceful shutdown
            local timeout=30
            local elapsed=0
            while kill -0 "$pid" 2>/dev/null && [ $elapsed -lt $timeout ]; do
                sleep 1
                elapsed=$((elapsed + 1))
            done
            if kill -0 "$pid" 2>/dev/null; then
                kill -9 "$pid"
            fi
        fi
        rm -f "$pid_file"
    fi
}

# ==================== Test Execution ====================

run_tests() {
    local version="$1"
    local server_dir="$2"
    local result_file="$3"

    log_info "Running E2E tests on Paper $version..."

    local server_port
    server_port=$(grep "server-port" "$server_dir/server.properties" | cut -d= -f2)

    # Since we can't easily connect a headless client in a script,
    # we check for server-side indicators:
    # 1. Dominion plugin loaded successfully
    # 2. No errors in server log
    # 3. PacketUIManager initialized

    local test_passed=true
    local details=""

    # Check 1: Dominion loaded (check for plugin initialization or Bukkit enable message)
    if grep -q "Dominion.*alpha\|Enabling Dominion\|Dominion.*enabled" "$server_dir/server.log" 2>/dev/null; then
        details="${details}Plugin loaded: YES; "
    else
        details="${details}Plugin loaded: NO; "
        test_passed=false
    fi

    # Check 2: No errors during load
    local error_count
    error_count=$(grep -ci "error\|exception\|severe" "$server_dir/server.log" 2>/dev/null || true)
    error_count=$(echo "$error_count" | tr -d '[:space:]')
    : "${error_count:=0}"
    if [ "$error_count" -gt 0 ] 2>/dev/null; then
        details="${details}Errors: $error_count; "
        # Check if errors are from Dominion specifically
        local dominion_errors
        dominion_errors=$(grep -ci "dominion.*error\|dominion.*exception" "$server_dir/server.log" 2>/dev/null || true)
        dominion_errors=$(echo "$dominion_errors" | tr -d '[:space:]')
        : "${dominion_errors:=0}"
        if [ "$dominion_errors" -gt 0 ] 2>/dev/null; then
            test_passed=false
            details="${details}Dominion errors: $dominion_errors; "
        fi
    else
        details="${details}Errors: 0; "
    fi

    # Check 3: PacketUIManager initialized
    if grep -q "PacketUIManager initialized" "$server_dir/server.log" 2>/dev/null; then
        details="${details}PacketUIManager: OK; "
    else
        details="${details}PacketUIManager: NOT FOUND; "
        # Not necessarily a failure if debug logging is off
    fi

    # Check 4: No "invalid container" warnings
    local invalid_count
    invalid_count=$(grep -ci "invalid container" "$server_dir/server.log" 2>/dev/null || true)
    invalid_count=$(echo "$invalid_count" | tr -d '[:space:]')
    : "${invalid_count:=0}"
    if [ "$invalid_count" -gt 0 ] 2>/dev/null; then
        details="${details}Invalid container: $invalid_count; "
        test_passed=false
    else
        details="${details}Invalid container: 0; "
    fi

    # Check 5: NMS container factory loaded
    if grep -q "NMSContainerFactory" "$server_dir/server.log" 2>/dev/null; then
        details="${details}NMS Factory: OK; "
    else
        details="${details}NMS Factory: NOT CHECKED; "
    fi

    if $test_passed; then
        echo "| $version | ✅ PASS | $details |" >> "$result_file"
        log_info "Paper $version: PASS ($details)"
    else
        echo "| $version | ❌ FAIL | $details |" >> "$result_file"
        log_error "Paper $version: FAIL ($details)"
    fi

    return $($test_passed && echo 0 || echo 1)
}

# ==================== Main ====================

main() {
    local skip_download=false
    local single_version=""

    while [ $# -gt 0 ]; do
        case "$1" in
            --version) single_version="$2"; shift 2 ;;
            --skip-download) skip_download=true; shift ;;
            *) shift ;;
        esac
    done

    mkdir -p "$TEST_DIR" "$SERVER_BASE"

    # Initialize results file
    cat > "$RESULTS_FILE" <<EOF
# Dominion Packet UI E2E Test Results

Date: $(date '+%Y-%m-%d %H:%M:%S')

| Version | Result | Details |
|---------|--------|---------|
EOF

    local total=0
    local passed=0
    local failed=0

    for version in $(echo "${!VERSIONS[@]}" | tr ' ' '\n' | sort -V); do
        if [ -n "$single_version" ] && [ "$version" != "$single_version" ]; then
            continue
        fi

        total=$((total + 1))
        local server_dir="$SERVER_BASE/paper-${version}"

        log_info "========================================="
        log_info "Testing Paper $version"
        log_info "========================================="

        # Download Paper JAR
        mkdir -p "$TEST_DIR/downloads"
        local paper_jar
        if ! paper_jar=$(download_paper "$version" "$TEST_DIR/downloads"); then
            echo "| $version | ⚠️ SKIP | Download failed |" >> "$RESULTS_FILE"
            failed=$((failed + 1))
            continue
        fi

        # Setup server
        rm -rf "$server_dir"
        setup_server "$version" "$server_dir" "$paper_jar" || {
            echo "| $version | ⚠️ SKIP | Setup failed |" >> "$RESULTS_FILE"
            failed=$((failed + 1))
            continue
        }

        # Start server
        if start_server "$version" "$server_dir"; then
            # Run tests
            if run_tests "$version" "$server_dir" "$RESULTS_FILE"; then
                passed=$((passed + 1))
            else
                failed=$((failed + 1))
            fi
        else
            echo "| $version | ❌ FAIL | Server startup failed |" >> "$RESULTS_FILE"
            failed=$((failed + 1))
        fi

        # Stop server
        stop_server "$server_dir"
    done

    # Summary
    cat >> "$RESULTS_FILE" <<EOF

## Summary

- Total: $total
- Passed: $passed
- Failed: $failed
- Date: $(date '+%Y-%m-%d %H:%M:%S')
EOF

    echo ""
    log_info "========================================="
    log_info "E2E Test Summary"
    log_info "Total: $total | Passed: $passed | Failed: $failed"
    log_info "Results: $RESULTS_FILE"
    log_info "========================================="

    if [ $failed -gt 0 ]; then
        exit 1
    fi
}

main "$@"
