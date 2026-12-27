#!/usr/bin/env bash
# setup-lab.sh - build the SivaLabs Reverse Engineering Lab from scratch.
#
#   bash setup-lab.sh
#
# Rebuilds the Python venv, downloads Temurin JDK 17, RePairip and APKEditor,
# and (re)creates the bin/ wrappers. Safe to run again: every step is skipped
# when its output already exists.
#
# Pairip.jar is not downloaded: it is shipped in tools/Pairip.jar.

set -euo pipefail

LAB_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$LAB_DIR"

JDK_URL="https://api.adoptium.net/v3/binary/latest/17/ga/linux/x64/jdk/hotspot/normal/eclipse?project=jdk"
REPAIRIP_URL="https://github.com/ispointer/RePairip/releases/download/2.9.20/RePairip-v2.9.20.jar"
APKEDITOR_URL="https://github.com/REAndroid/APKEditor/releases/download/V1.4.9/APKEditor-1.4.9.jar"

mkdir -p tools input work jdk venv

say() { printf '\n==> %s\n' "$*"; }

# ---------------------------------------------------------------------------
# 1. Python 3.12 venv
# ---------------------------------------------------------------------------
say "Python venv -> venv/"
if [ -x venv/bin/python ]; then
    echo "    venv already present"
else
    python3 -m venv venv
fi
PIP_USER=0 venv/bin/python -m pip install --quiet --upgrade pip

# ---------------------------------------------------------------------------
# 2. Temurin JDK 17
# ---------------------------------------------------------------------------
say "Temurin JDK 17 -> jdk/"
if [ -x jdk/bin/java ]; then
    echo "    jdk already present: $(jdk/bin/java -version 2>&1 | head -n 1)"
else
    tmp="$(mktemp -d)"
    curl -fL --retry 3 -o "$tmp/jdk17.tar.gz" "$JDK_URL"
    tar -xzf "$tmp/jdk17.tar.gz" -C jdk --strip-components=1
    rm -rf "$tmp"
    echo "    installed: $(jdk/bin/java -version 2>&1 | head -n 1)"
fi

# ---------------------------------------------------------------------------
# 3. Tools
# ---------------------------------------------------------------------------
say "Tools -> tools/"
if [ -f tools/Pairip.jar ]; then
    echo "    tools/Pairip.jar (bundled)"
else
    echo "    ERROR: tools/Pairip.jar is missing. Copy the user-supplied Pairip.jar into tools/." >&2
    exit 1
fi

if [ -f tools/RePairip-v2.9.20.jar ]; then
    echo "    tools/RePairip-v2.9.20.jar"
else
    curl -fL --retry 3 -o tools/RePairip-v2.9.20.jar "$REPAIRIP_URL"
    echo "    downloaded tools/RePairip-v2.9.20.jar"
fi

if [ -f tools/APKEditor-1.4.9.jar ]; then
    echo "    tools/APKEditor-1.4.9.jar"
else
    curl -fL --retry 3 -o tools/APKEditor-1.4.9.jar "$APKEDITOR_URL"
    echo "    downloaded tools/APKEditor-1.4.9.jar"
fi

# ---------------------------------------------------------------------------
# 4. Wrappers -> bin/
# ---------------------------------------------------------------------------
say "Wrappers -> bin/"

write_wrapper() {  # write_wrapper <name> <jar>
    local name="$1" jar="$2"
    cat > "bin/$name" <<EOF
#!/usr/bin/env bash
# bin/$name - wrapper for tools/$jar
set -euo pipefail
LAB_DIR="\$(cd "\$(dirname "\$(readlink -f "\${BASH_SOURCE[0]}")")/.." && pwd)"
JAVA_BIN=java
if [ -n "\${JAVA_HOME:-}" ] && [ -x "\$JAVA_HOME/bin/java" ]; then
    JAVA_BIN="\$JAVA_HOME/bin/java"
elif [ -x "\$LAB_DIR/jdk/bin/java" ]; then
    JAVA_BIN="\$LAB_DIR/jdk/bin/java"
fi
exec "\$JAVA_BIN" -jar "\$LAB_DIR/tools/$jar" "\$@"
EOF
    chmod +x "bin/$name"
    echo "    bin/$name -> tools/$jar"
}

write_wrapper pairip   Pairip.jar
write_wrapper repairip RePairip-v2.9.20.jar
write_wrapper apkeditor APKEditor-1.4.9.jar

chmod +x bin/relab env.sh setup-lab.sh 2>/dev/null || true
[ -f input/.gitkeep ] || touch input/.gitkeep

say "Done. Next:"
echo "    source env.sh"
echo "    relab doctor"
