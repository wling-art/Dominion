#!/bin/bash
# Combined: start server, wait for ready, run E2E, stop server
set -e

SERVER_DIR="/workspace/Dominion/e2e-test-results/servers/paper-1.21.4"
JAVA="/workspace/jdk25/jdk-25.0.3+9/bin/java"

cd "$SERVER_DIR"
rm -f logs/*.log.gz logs/latest.log

echo "[SCRIPT] Starting Paper 1.21.4 with Java 25..."
"$JAVA" -Xmx512M -Xms256M -jar paper.jar --nogui &
SERVER_PID=$!
echo "[SCRIPT] Server PID: $SERVER_PID"

# Wait for "Done" message (max 120s)
echo "[SCRIPT] Waiting for server to be ready..."
for i in $(seq 1 120); do
    if grep -q "Done (" logs/latest.log 2>/dev/null; then
        echo "[SCRIPT] Server ready!"
        break
    fi
    if ! kill -0 $SERVER_PID 2>/dev/null; then
        echo "[SCRIPT] Server died during startup!"
        exit 1
    fi
    sleep 1
done

# Check if it started
if ! grep -q "Done (" logs/latest.log 2>/dev/null; then
    echo "[SCRIPT] Server startup timeout!"
    kill $SERVER_PID 2>/dev/null
    exit 1
fi

# OP the bot (in case ops.json wasn't picked up)
echo "op E2E_TestBot" > /proc/$SERVER_PID/fd/0 2>/dev/null || true
sleep 2

# Run E2E test
echo "[SCRIPT] Running E2E test..."
cd /workspace/Dominion
NODE_PATH=/tmp/node_modules:/opt/data/node_modules node scripts/e2e-1.21.4.js 25699
E2E_EXIT=$?

# Stop server
echo "[SCRIPT] Stopping server..."
kill $SERVER_PID 2>/dev/null
wait $SERVER_PID 2>/dev/null || true

echo "[SCRIPT] E2E exit code: $E2E_EXIT"
exit $E2E_EXIT
