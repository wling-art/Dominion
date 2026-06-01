#!/usr/bin/env bash
#
# Download Paper server jars for all 7 versions for E2E testing
#
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_DIR="$(dirname "$SCRIPT_DIR")"
SERVER_DIR="$PROJECT_DIR/build/test-servers"

# PaperMC API base
PAPER_API="https://api.papermc.io/v2/projects/paper"

# Version -> latest build mapping
declare -A VERSION_BUILDS
VERSION_BUILDS["1.20.1"]="1.20.1"
VERSION_BUILDS["1.21"]="1.21"
VERSION_BUILDS["1.21.4"]="1.21.4"
VERSION_BUILDS["1.21.6"]="1.21.6"
VERSION_BUILDS["1.21.8"]="1.21.8"
VERSION_BUILDS["1.21.9"]="1.21.9"
VERSION_BUILDS["26.x"]="1.21.9"  # v26 NMS maps to 1.21.9 Paper API

PORT_BASE=25565
i=0

for version in "1.20.1" "1.21" "1.21.4" "1.21.6" "1.21.8" "1.21.9" "26.x"; do
    api_version="${VERSION_BUILDS[$version]}"
    port=$((PORT_BASE + i))
    server_dir="$SERVER_DIR/$version"

    echo "--- Setting up $version (port $port) ---"

    mkdir -p "$server_dir"

    # Get latest build
    echo "  Fetching latest build for $api_version..."
    builds_json=$(curl -s "$PAPER_API/versions/$api_version/builds")
    latest_build=$(echo "$builds_json" | python3 -c "import sys,json; builds=json.load(sys.stdin)['builds']; print(builds[-1]['build'])" 2>/dev/null || echo "")

    if [[ -z "$latest_build" ]]; then
        echo "  [WARN] Could not fetch build for $api_version, skipping"
        i=$((i + 1))
        continue
    fi

    jar_name="paper-$api_version-$latest_build.jar"
    download_url="$PAPER_API/versions/$api_version/builds/$latest_build/downloads/$jar_name"

    if [[ ! -f "$server_dir/paper.jar" ]]; then
        echo "  Downloading $jar_name (build $latest_build)..."
        curl -sL "$download_url" -o "$server_dir/paper.jar"
    else
        echo "  Paper jar already exists, skipping download"
    fi

    # Accept EULA
    echo "eula=true" > "$server_dir/eula.txt"

    # Create server.properties
    cat > "$server_dir/server.properties" <<EOF
server-port=$port
online-mode=false
white-list=false
gamemode=creative
level-type=flat
spawn-protection=0
EOF

    # Create ops.json (give test bot OP)
    cat > "$server_dir/ops.json" <<'EOF'
[
  {
    "name": "E2ETestBot",
    "level": 4,
    "bypassesPlayerLimit": true
  }
]
EOF

    # Create start script
    cat > "$server_dir/start.sh" <<EOF
#!/bin/bash
cd "$server_dir"
java -Xms512M -Xmx1G -jar paper.jar --nogui
EOF
    chmod +x "$server_dir/start.sh"

    # Create plugins directory and copy plugin
    mkdir -p "$server_dir/plugins"
    plugin_jar=$(find "$PROJECT_DIR/build/libs" -name "Dominion-*-lite.jar" | head -1)
    if [[ -n "$plugin_jar" ]]; then
        cp "$plugin_jar" "$server_dir/plugins/"
        echo "  Plugin copied to plugins/"
    else
        echo "  [WARN] Plugin JAR not found. Run ./gradlew shadowJar first."
    fi

    echo "  Server setup complete for $version"
    i=$((i + 1))
done

echo ""
echo "All servers configured. Run ./scripts/run-e2e-tests.sh to start testing."
echo "Or start individual servers: ./build/test-servers/<version>/start.sh"
