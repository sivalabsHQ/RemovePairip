#!/usr/bin/env bash
# SivaLabs Reverse Engineering Lab - environment
#
# Usage:  source env.sh
#
# Sets up the lab shell: exports LAB (lab name), LAB_DIR (lab root),
# JAVA_HOME (bundled JDK 17 if present), VIRTUAL_ENV (venv if present),
# activates the venv and puts bin/ and jdk/bin/ on PATH.

LAB="SivaLabs Reverse Engineering Lab"
LAB_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
export LAB LAB_DIR

# Bundled Temurin JDK 17 (installed by setup-lab.sh). If it is missing
# (for example in CI, where setup-java provides Java), keep the current one.
if [ -x "$LAB_DIR/jdk/bin/java" ]; then
    export JAVA_HOME="$LAB_DIR/jdk"
    export PATH="$JAVA_HOME/bin:$PATH"
fi

# Python 3.12 venv (created by setup-lab.sh).
if [ -f "$LAB_DIR/venv/bin/activate" ]; then
    export VIRTUAL_ENV="$LAB_DIR/venv"
    # shellcheck disable=SC1091
    . "$VIRTUAL_ENV/bin/activate"
fi

export PATH="$LAB_DIR/bin:$PATH"

echo "[env] $LAB"
echo "[env] LAB_DIR=$LAB_DIR"
echo "[env] JAVA_HOME=${JAVA_HOME:-<not set>}"
echo "[env] VIRTUAL_ENV=${VIRTUAL_ENV:-<not set>}"
