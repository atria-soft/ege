#!/usr/bin/env bash
# The picture net of ege (gale/doc/RENDER_R4.md section 5.1): fixed scenes of ege drawn by a gale application without ewol
# (src/test/org/atriasoft/ege/scenecheck, run through Gale.run), each captured to a PNG. The pictures of dementia's reference
# images do not see ege's skybox, post-process, textured materials or debug views: these do.
#
#   tools/scene-check.sh record  [SCENE...]   draws each scene twice, requires the two pictures equal, and writes it into
#                                             the reference folder (committed)
#   tools/scene-check.sh compare [SCENE...]   draws each scene into OUTDIR and compares it with its reference: PASS or FAIL
#                                             per scene, a diff image on failure
#
# Scenes (without SCENE, all): materials skybox postprocess debug. They are drawn in a window of 640x360 (960x540 for debug) in their own virtual
# X server (Xvfb, picked with -displayfd: safe in parallel) with the software OpenGL of Mesa (llvmpipe): the same pictures on
# every machine. Programs: the legacy ones of the samples of ege (src/testResources/resources/sceneCheck). The Vulkan mode
# (--backend vulkan, headless, lavapipe, one tolerance per scene) comes with lot R4.3h of the doc.
# A scene that is not drawn by llvmpipe (the GL_RENDERER line of its log) fails: the references are its pixels.
# Needs a build of the module with its test classes (mvn -o test-compile), Xvfb and ImageMagick's compare.
# Exit status: 0 when every scene passed (or was recorded), 1 otherwise, 2 for a wrong use or a missing tool.
#
# Environment:
#   REF_DIR=DIR       the reference folder (default tools/scene-check, in the repository: they are committed)
#   OUTDIR=DIR        where the scenes are drawn, with the logs and the diff images (default target/scene-check)
#   SCENE_FUZZ=N      percent of difference of a channel under which two pixels are the same (default 0)
#   SCENE_MAX_PIXELS=N  number of different pixels a scene may have and still pass (default 0)
#   SCENE_TIMEOUT=S   seconds a scene may take before it is killed (default 120)
#   SCENE_SHADERS=D   the dialect of the programs of the scenes: legacy (default, the ones the samples use) or native (their
#                     #version 450 twins, src/testResources/resources/sceneCheck/data/*Native.*): the same references, 0 pixel
# Heavy: run it as `lourd -c tools/scene-check.sh compare`, its output in a file.
set -u

MODE=${1:-}
case "$MODE" in
	record | compare) shift ;;
	*)
		sed -n '2,26p' "$0" | sed 's/^# \{0,1\}//'
		exit 2
		;;
esac
KNOWN_SCENES="materials skybox postprocess debug"
BACKEND=gl
SCENES=()
while [ $# -gt 0 ]; do
	case "$1" in
		--backend) BACKEND=${2:-}; shift 2 || shift ;;
		--backend=*) BACKEND=${1#--backend=}; shift ;;
		*) SCENES+=("$1"); shift ;;
	esac
done
[ "$BACKEND" = gl ] || { echo "scene-check: only --backend gl for now (the Vulkan mode is lot R4.3h)" >&2; exit 2; }
[ ${#SCENES[@]} -gt 0 ] || read -r -a SCENES <<< "$KNOWN_SCENES"
for scene in "${SCENES[@]}"; do
	if ! [[ "$scene" =~ ^[a-z]+$ ]] || [[ " $KNOWN_SCENES " != *" $scene "* ]]; then
		echo "scene-check: unknown scene '$scene' (scenes: $KNOWN_SCENES)" >&2
		exit 2
	fi
done
for tool in Xvfb compare; do
	command -v "$tool" > /dev/null || { echo "scene-check: '$tool' is not installed" >&2; exit 2; }
done

cd "$(dirname "$0")/.." || exit 2
[ -n "${JAVA_HOME:-}" ] || . ../.island/manifest/java-home.sh
FUZZ=${SCENE_FUZZ:-0}
MAX_PIXELS=${SCENE_MAX_PIXELS:-0}
TIMEOUT=${SCENE_TIMEOUT:-120}
SHADERS=${SCENE_SHADERS:-legacy}
case "$SHADERS" in
	legacy | native) ;;
	*) echo "scene-check: SCENE_SHADERS is legacy or native, not '$SHADERS'" >&2; exit 2 ;;
esac
REF_DIR=${REF_DIR:-tools/scene-check}
OUT=${OUTDIR:-target/scene-check}
mkdir -p "$REF_DIR" "$OUT"
REF_DIR=$(cd "$REF_DIR" && pwd)
OUT=$(cd "$OUT" && pwd)
JAVA=$JAVA_HOME/bin/java
if [ ! -d target/test-classes/org/atriasoft/ege/scenecheck ]; then
	echo "scene-check: the test classes are not built (mvn -o test-compile)" >&2
	exit 2
fi
if [ ! -f target/cp-test.txt ] || [ pom.xml -nt target/cp-test.txt ]; then
	MAVEN_OPTS="-Xmx512m" /usr/bin/mvn -o -q dependency:build-classpath -Dmdep.outputFile=target/cp-test.txt \
		-Dmdep.includeScope=test || { echo "scene-check: the classpath could not be written" >&2; exit 2; }
fi

# Xvfb picks a free display itself and writes its number: safe for parallel runs.
DISPLAY_FILE=$(mktemp)
Xvfb -displayfd 3 -screen 0 "1280x720x24" -ac +extension GLX +render -noreset 3> "$DISPLAY_FILE" 2> "$OUT/xvfb.log" &
XVFB_PID=$!
RUN_PID=
cleanup() {
	trap - EXIT INT TERM HUP
	if [ -n "$RUN_PID" ]; then
		kill -- "-$RUN_PID" 2> /dev/null
		sleep 1
		kill -9 -- "-$RUN_PID" 2> /dev/null
	fi
	kill "$XVFB_PID" 2> /dev/null
	rm -f "$DISPLAY_FILE"
}
trap cleanup EXIT
trap 'exit 130' INT TERM HUP
for _ in $(seq 50); do
	[ -s "$DISPLAY_FILE" ] && break
	sleep 0.1
done
[ -s "$DISPLAY_FILE" ] || { echo "scene-check: Xvfb did not start (see $OUT/xvfb.log)" >&2; exit 2; }
export DISPLAY=":$(cat "$DISPLAY_FILE")"
unset WAYLAND_DISPLAY
# The same pictures on every machine: the software OpenGL of Mesa, never the graphics card.
export LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe LP_NUM_THREADS=${LP_NUM_THREADS:-4}

# draw SCENE FILE: draws the scene into FILE; 0 when it did.
draw() {
	local scene=$1 file=$2 log="$OUT/$1.log"
	rm -f "$file"
	setsid timeout -k 5 "$TIMEOUT" "$JAVA" -Xmx1g --enable-native-access=ALL-UNNAMED -Dscenecheck.shaders="$SHADERS" \
		-cp "target/test-classes:target/classes:$(cat target/cp-test.txt)" \
		org.atriasoft.ege.scenecheck.SceneCheckRun "$scene" "$file" > "$log" 2>&1 &
	RUN_PID=$!
	wait "$RUN_PID"
	local status=$?
	kill -- "-$RUN_PID" 2> /dev/null
	RUN_PID=
	if [ "$status" -ne 0 ]; then
		echo "  the scene ended with the status $status (see $log)" >&2
		return 1
	fi
	if [ ! -s "$file" ]; then
		echo "  no picture was written (see $log)" >&2
		return 1
	fi
	# the pictures are the ones of llvmpipe: a graphics card (or another driver) draws other pixels
	if ! grep -q "^scene-check-run: GL_RENDERER=.*llvmpipe" "$log"; then
		echo "  the scene was not drawn by llvmpipe: $(grep -m1 '^scene-check-run: GL_RENDERER=' "$log" || echo 'no GL_RENDERER line') (see $log)" >&2
		return 1
	fi
	if grep -q "Exception\|Error:\|ERROR" "$log"; then
		echo "  errors in $log:" >&2
		grep -n "Exception\|Error:\|ERROR" "$log" | head -3 >&2
		return 1
	fi
	return 0
}

# differ REFERENCE CURRENT DIFF: prints the number of pixels that differ by more than the fuzz
differ() {
	local count
	count=$(compare -metric AE -fuzz "${FUZZ}%" "$1" "$2" "$3" 2>&1 > /dev/null)
	count=${count%% *}
	if ! [[ "$count" =~ ^[0-9]+(\.[0-9]+)?(e[+-]?[0-9]+)?$ ]]; then
		echo "cannot compare: $count"
		return 1
	fi
	awk -v n="$count" 'BEGIN { printf "%d", n }'
}

failed=0
for scene in "${SCENES[@]}"; do
	if [ "$MODE" = record ]; then
		# Drawn twice aside: the committed reference stays until two equal pictures exist.
		first="$OUT/recorded-$scene-1.png"
		second="$OUT/recorded-$scene-2.png"
		if draw "$scene" "$first" && draw "$scene" "$second"; then
			count=$(differ "$first" "$second" "$OUT/diff-recorded-$scene.png") || { echo "FAIL     $scene ($count)"; failed=1; continue; }
			if [ "$count" -ne 0 ]; then
				echo "FAIL     $scene (not recorded: two runs differ by $count pixels, see $OUT/diff-recorded-$scene.png)"
				failed=1
				continue
			fi
			rm -f "$OUT/diff-recorded-$scene.png"
			mv -f "$first" "$REF_DIR/$scene.png"
			echo "RECORDED $scene ($(stat -c %s "$REF_DIR/$scene.png") bytes, two runs equal)"
		else
			echo "FAIL     $scene (not recorded)"
			failed=1
		fi
		continue
	fi
	reference="$REF_DIR/$scene.png"
	if [ ! -s "$reference" ]; then
		echo "FAIL     $scene (no reference: tools/scene-check.sh record $scene)"
		failed=1
		continue
	fi
	current="$OUT/$scene.png"
	if ! draw "$scene" "$current"; then
		echo "FAIL     $scene (not drawn)"
		failed=1
		continue
	fi
	diff="$OUT/diff-$scene.png"
	rm -f "$diff"
	if ! count=$(differ "$reference" "$current" "$diff"); then
		echo "FAIL     $scene ($count)"
		failed=1
	elif [ "$count" -le "$MAX_PIXELS" ]; then
		echo "PASS     $scene ($count pixels differ, at most $MAX_PIXELS, fuzz ${FUZZ}%)"
		rm -f "$diff"
	else
		echo "FAIL     $scene ($count pixels differ, at most $MAX_PIXELS, fuzz ${FUZZ}%): $diff"
		failed=1
	fi
done
exit $failed
