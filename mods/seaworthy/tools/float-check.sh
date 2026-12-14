#!/usr/bin/env bash
# In-game float check: starts the NeoForge dev server with Sable, floats a test hull in a real ocean, floods it and
# checks the heights. Exits non-zero if a check fails. Takes about 8 minutes and needs JAVA_HOME set to Java 21.
#
#   mods/seaworthy/tools/float-check.sh
# Set FLEET_CHECK=1 for the 25-boat benchmark instead of the single-ship damage tests.
# Optional: set CREATE_JAR and AERONAUTICS_JAR to installed NeoForge jar paths to exercise the live pump too.
#
# It uses its own game folder and world (neoforge/run-floatcheck, deleted first), and downloads Sable from the same
# maven the build uses. It isn't part of `gradle build`: the physics engine makes it slow.
set -u
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../../.." && pwd)"
SABLE="$(grep '^sable_version=' "$HERE/../gradle.properties" | cut -d= -f2)"
RUN="$HERE/../neoforge/run-floatcheck"
LOG="$RUN/server.log"
PORT=25585
PASS="$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')"
# Where a sub-level's first plot starts, in Sable's plot grid.
PLOT=20481032
EXPECT_SEALED=64.75
EXPECT_FLOODED=63.1
TOLERANCE=0.25
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"
GRADLE_INIT="$(mktemp)"
FAILED=0

rcon() { "$JAVA" "$HERE/Rcon.java" "$PORT" "$PASS" "$@"; }
check() { # name value expected tolerance
    if [[ "$2" =~ ^-?[0-9]+([.][0-9]+)?$ ]] && awk -v v="$2" -v e="$3" -v t="$4" 'BEGIN { d = v - e; if (d < 0) d = -d; exit !(d <= t) }'; then
        echo "PASS $1: $2 (expected $3)"
    else
        echo "FAIL $1: $2 (expected $3 +/- $4)"
        FAILED=1
    fi
}
height() { rcon 'sable info @l' | grep -E 'Position' | sed -E 's/.*Position: *//' | awk '{print $2}'; }
flooded() { rcon 'seaworthy status' | grep -E '#1' | sed -E 's/.*#1: *[<>]?([0-9]+)%.*/\1/'; }

volume() { rcon 'seaworthy status' | sed -nE 's/.*#1: .*flooded \(([0-9.]+) of .*/\1/p'; }
finish() {
    rcon stop >/dev/null 2>&1
    [ -n "${SERVER:-}" ] && wait "$SERVER" 2>/dev/null
    rm -f "$GRADLE_INIT"
}
trap finish EXIT

rm -rf "$RUN"
mkdir -p "$RUN/mods"
for mod in "${CREATE_JAR:-}" "${AERONAUTICS_JAR:-}"; do
    if [ -n "$mod" ]; then cp "$mod" "$RUN/mods/" || exit 2; fi
done
JAR="$RUN/mods/sable-neoforge-1.21.1-$SABLE.jar"
curl -fsSL -o "$JAR" "https://maven.ryanhcode.dev/releases/dev/ryanhcode/sable/sable-neoforge-1.21.1/$SABLE/sable-neoforge-1.21.1-$SABLE.jar" \
    || { echo "Couldn't download Sable $SABLE"; exit 2; }
cat > "$RUN/server.properties" <<EOF
enable-rcon=true
rcon.port=$PORT
rcon.password=$PASS
server-ip=127.0.0.1
server-port=25586
online-mode=false
EOF
cat > "$GRADLE_INIT" <<EOF
allprojects {
    afterEvaluate { p ->
        if (p.path == ':seaworthy:neoforge') p.neoForge.runs.server.gameDirectory = p.file('run-floatcheck')
    }
}
EOF
(cd "$ROOT" && ./gradlew --init-script "$GRADLE_INIT" :seaworthy:neoforge:runServer --console=plain >"$LOG" 2>&1) &
SERVER=$!

for _ in $(seq 1 180); do
    grep -qE 'Done \([0-9.]+s\)!' "$LOG" && break
    kill -0 "$SERVER" 2>/dev/null || { tail -20 "$LOG"; echo "The server stopped while starting"; exit 2; }
    sleep 2
done
grep -qE 'Done \([0-9.]+s\)!' "$LOG" || { echo "The server didn't start"; exit 2; }

OCEAN="$(rcon 'locate biome minecraft:deep_ocean' | grep -E 'nearest')"
X="$(echo "$OCEAN" | sed -E 's/.*\[(-?[0-9]+), [^,]+, (-?[0-9]+)\].*/\1/')"
Z="$(echo "$OCEAN" | sed -E 's/.*\[(-?[0-9]+), [^,]+, (-?[0-9]+)\].*/\2/')"
[ -n "$X" ] || { echo "No ocean found: $OCEAN"; exit 2; }
rcon "forceload add $((X - 16)) $((Z - 16)) $((X + 32)) $((Z + 16))" >/dev/null
sleep 15

# A 15 x 11 oak hull with 8-high walls and an open top, built sitting in the sea so it leaves a hole behind.
rcon "fill $X 60 $((Z - 5)) $((X + 14)) 68 $((Z + 5)) minecraft:oak_planks hollow" >/dev/null
sleep 3
rcon "fill $((X + 1)) 68 $((Z - 4)) $((X + 13)) 68 $((Z + 4)) minecraft:air" >/dev/null
sleep 3
rcon "sable assemble area $X 60 $((Z - 5)) $((X + 14)) 68 $((Z + 5))" >/dev/null
sleep 30
check "sealed hull floats" "$(height)" "$EXPECT_SEALED" "$TOLERANCE"
check "sealed hull is dry" "$(flooded)" 0 0

# Use an elevated basin so the fleet does not depend on coastline shape.
if [[ "${FLEET_CHECK:-0}" == 1 ]]; then
    rcon 'forceload add -64 -48 63 47' 'gamerule commandModificationBlockLimit 500000' 'gamerule doMobSpawning false' 'tick rate 40'
    sleep 7
    rcon 'fill -59 160 -39 59 180 39 minecraft:stone hollow' 'fill -58 161 -38 58 180 38 water'
    blocks=(); ships=()
    for x in -53 -35 -17 1 19 37; do
        for z in -32 -15 2 19; do
            blocks+=("fill $x 177 $z $((x+14)) 185 $((z+10)) oak_planks hollow" "fill $((x+1)) 185 $((z+1)) $((x+13)) 185 $((z+9)) air")
            ships+=("sable assemble area $x 177 $z $((x+14)) 185 $((z+10))")
        done
    done
    rcon "${blocks[@]}"
    rcon "${ships[@]}"
    sleep 12
    for n in 1 2 3; do
        rcon 'tick sprint 1200t'
        for i in {1..120}; do
            sleep 1
            if [[ $(grep -c 'Sprint completed' "$LOG") -ge $n ]]; then break; fi
        done
        if [[ $(grep -c 'Sprint completed' "$LOG") -lt $n ]]; then
            echo "FAIL fleet sprint timed out"
            exit 1
        fi
        grep 'Sprint completed' "$LOG" | tail -1
        rcon 'tick query'
    done
    report="$(rcon 'seaworthy fleet')"
    echo "$report"
    if [[ "$report" != *"25 tracked, 0 without a current scan. 0 of 25 holds wet,"* ]] ||
            ! grep -qE '[1-9][0-9]* reused' <<<"$report" ||
            grep -qE 'Seaworthy stopped|Couldn.t work out' "$LOG"; then
        echo "FAIL expected 25 dry holds and stationary sample reuse"
        exit 1
    fi
    exit "$FAILED"
fi

rcon "setblock $((PLOT + 7)) 128 $((PLOT + 5)) minecraft:air" >/dev/null
sleep 60
PART="$(flooded)"
if ! rcon 'seaworthy status' | grep -q 'Deepest submerged opening near'; then
    echo "FAIL no submerged opening location for the keel breach"
    FAILED=1
fi
if [ "${PART:-0}" -gt 0 ] && [ "${PART:-0}" -lt 30 ]; then
    echo "PASS flooding is gradual: $PART% after 60s"
else
    echo "FAIL flooding is gradual: ${PART:-none}% after 60s"
    FAILED=1
fi
# A patch must stop the leak without deleting or draining the water already on board.
rcon "setblock $((PLOT + 7)) 128 $((PLOT + 5)) minecraft:oak_planks" >/dev/null
sleep 3
TRAPPED="$(volume)"
sleep 5
check "repair retains water" "$(volume)" "$TRAPPED" 0.02
if ! rcon 'seaworthy status' | grep -q '#1: .*no leaks'; then
    echo "FAIL leak still reported after repair"
    FAILED=1
fi
rcon "setblock $((PLOT + 7)) 128 $((PLOT + 5)) minecraft:air" >/dev/null
sleep 240
check "flooded hull settles" "$(height)" "$EXPECT_FLOODED" "$TOLERANCE"

if [ -n "${CREATE_JAR:-}" ]; then
    rcon "setblock $((PLOT + 7)) 128 $((PLOT + 5)) minecraft:oak_planks" >/dev/null
    sleep 3
    # A bare pump facing up has a submerged intake inside the dry-space mask. Sable must not
    # reach through it to the parent sea and fill the plot with real water blocks.
    rcon "setblock $((PLOT + 7)) 130 $((PLOT + 5)) create:mechanical_pump[facing=up]" \
         "setblock $((PLOT + 6)) 130 $((PLOT + 5)) create:cogwheel[axis=y]" \
         "setblock $((PLOT + 6)) 129 $((PLOT + 5)) create:creative_motor[facing=up]{ScrollValue:128}" >/dev/null
    sleep 4
    if ! rcon 'seaworthy status' | grep -q '1 pump running, -8.00'; then
        echo "FAIL 128 RPM pump did not remove 8 cubic metres per second"
        FAILED=1
    fi
    for _ in $(seq 1 65); do
        [ "$(volume)" = "0.00" ] && break
        sleep 2
    done
    check "pump drains the hold" "$(volume)" 0 0
    for y in 129 131; do
        if ! rcon "execute if block $((PLOT + 7)) $y $((PLOT + 5)) minecraft:air" | grep -q 'Test passed'; then
            echo "FAIL open pump placed fluid inside the hull at y=$y"
            FAILED=1
        fi
    done
fi

if grep -qE 'Seaworthy stopped|Couldn.t work out' "$LOG"; then
    echo "FAIL Seaworthy logged an error:"
    grep -E 'Seaworthy stopped|Couldn.t work out' "$LOG" | head -5
    FAILED=1
else
    echo "PASS no Seaworthy errors in the log"
fi
[ "$FAILED" = 0 ] && echo "All float checks passed." || echo "Some float checks failed; see $LOG"
exit "$FAILED"
