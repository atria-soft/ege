#!/usr/bin/env bash
# The check of ViewShapes on a real device (lot R4.6b of gale/doc/RENDER_R4_EDITORS.md): one case for each shape the editors draw (lines,
# boxes in lines, planes, spheres, cylinders, cones, capsules, boxes, triangles, checker meshes), drawn over a terrain the render API
# draws through ViewShapes in the scope of a view (src/test/org/atriasoft/ege/scenecheck/ViewShapesCheck*). Each case is drawn twice
# (the two pictures must be equal) and must change at least one pixel of the terrain alone. The shapes were compared with the
# facade's ResourceColored3DObject while it existed (lot R4.6b); the comparison went with it (lot R4.6h).
#
#   tools/view-shapes-check.sh [gl]         OpenGL (llvmpipe, a virtual X server of its own): every case drawn, stable, visible
#                                           ("compare" is the old name of this mode)
#   tools/view-shapes-check.sh vulkan       The same on lavapipe, without a window and without X, under the validation layer (with its
#                                           synchronization validation): 0 validation message from the instance to its destruction
#
# A picture of each case goes to OUTDIR/MODE/NAME.png, the number of pixels each case draws is in the log.
#
# OUTDIR (default target/view-shapes-check), CHECK_TIMEOUT (default 300 s), GALE_VK_ICD (the lavapipe ICD file).
# Heavy: run it as `lourd -c tools/view-shapes-check.sh`, its output in a file. Needs the test classes (mvn -o test-compile).
# Exit status: 0 when every check held, 1 otherwise, 2 for a wrong use or a missing tool.
set -u

MODE=${1:-gl}
case "$MODE" in
	gl | compare) MODE=gl ;;
	vulkan) ;;
	*)
		sed -n '2,19p' "$0" | sed 's/^# \{0,1\}//'
		exit 2
		;;
esac

cd "$(dirname "$0")/.." || exit 2
[ -n "${JAVA_HOME:-}" ] || . ../.island/manifest/java-home.sh
export LC_ALL=C.UTF-8 LANG=C.UTF-8 TZ=UTC
unset LANGUAGE GDK_SCALE GDK_DPI_SCALE QT_SCALE_FACTOR QT_AUTO_SCREEN_SCALE_FACTOR J2D_UISCALE JAVA_TOOL_OPTIONS _JAVA_OPTIONS JDK_JAVA_OPTIONS
TIMEOUT=${CHECK_TIMEOUT:-300}
OUT=${OUTDIR:-target/view-shapes-check}
mkdir -p "$OUT"
OUT=$(cd "$OUT" && pwd)
JAVA=$JAVA_HOME/bin/java
if [ ! -d target/test-classes/org/atriasoft/ege/scenecheck ]; then
	echo "view-shapes-check: the test classes are not built (mvn -o test-compile)" >&2
	exit 2
fi
if [ ! -f target/cp-test.txt ] || [ pom.xml -nt target/cp-test.txt ]; then
	MAVEN_OPTS="-Xmx512m" /usr/bin/mvn -o -q dependency:build-classpath -Dmdep.outputFile=target/cp-test.txt \
		-Dmdep.includeScope=test ${MVN_REPO:+-Dmaven.repo.local=$MVN_REPO} || { echo "view-shapes-check: the classpath could not be written" >&2; exit 2; }
fi

XVFB_PID=
DISPLAY_FILE=
RUN_PID=
cleanup() {
	trap - EXIT INT TERM HUP
	if [ -n "$RUN_PID" ]; then
		kill -- "-$RUN_PID" 2> /dev/null
		sleep 1
		kill -9 -- "-$RUN_PID" 2> /dev/null
	fi
	[ -z "$XVFB_PID" ] || kill "$XVFB_PID" 2> /dev/null
	[ -z "$DISPLAY_FILE" ] || rm -f "$DISPLAY_FILE"
}
trap cleanup EXIT
trap 'exit 130' INT TERM HUP

if [ "$MODE" = gl ]; then
	command -v Xvfb > /dev/null || { echo "view-shapes-check: 'Xvfb' is not installed" >&2; exit 2; }
	# Xvfb picks a free display itself and writes its number: safe in parallel, never :99 nor :101.
	DISPLAY_FILE=$(mktemp)
	Xvfb -displayfd 3 -screen 0 "1280x720x24" -ac +extension GLX +render -noreset 3> "$DISPLAY_FILE" 2> "$OUT/xvfb.log" &
	XVFB_PID=$!
	for _ in $(seq 50); do
		[ -s "$DISPLAY_FILE" ] && break
		sleep 0.1
	done
	[ -s "$DISPLAY_FILE" ] || { echo "view-shapes-check: Xvfb did not start (see $OUT/xvfb.log)" >&2; exit 2; }
	export DISPLAY=":$(cat "$DISPLAY_FILE")"
	unset WAYLAND_DISPLAY
	export LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe LP_NUM_THREADS=${LP_NUM_THREADS:-4}
	unset XMODIFIERS GTK_IM_MODULE QT_IM_MODULE SDL_IM_MODULE
	mkdir -p "$OUT/xdg" && chmod 700 "$OUT/xdg" && XDG_RUNTIME_DIR=$(cd "$OUT/xdg" && pwd) && export XDG_RUNTIME_DIR
	export DBUS_SESSION_BUS_ADDRESS="unix:path=$XDG_RUNTIME_DIR/nobus" NO_AT_BRIDGE=1
	# OpenGL pinned: Vulkan is the default of gale since R6bis
	RUN_OPTIONS=(-Dgale.backend=gl)
	DEVICE_LINE=GL_RENDERER
else
	ldconfig -p 2> /dev/null | grep -q 'libvulkan\.so\.1' || [ -e /usr/lib/libvulkan.so.1 ] || [ -e /usr/lib64/libvulkan.so.1 ] \
		|| { echo "view-shapes-check: libvulkan.so.1 is missing (package vulkan-icd-loader)" >&2; exit 2; }
	LAVAPIPE=${GALE_VK_ICD:-/usr/share/vulkan/icd.d/lvp_icd.json}
	[ -f "$LAVAPIPE" ] || { echo "view-shapes-check: $LAVAPIPE is missing (package vulkan-swrast)" >&2; exit 2; }
	[[ "$(basename "$LAVAPIPE")" == lvp_icd* ]] || { echo "view-shapes-check: $LAVAPIPE is not lavapipe's ICD: never a real GPU" >&2; exit 2; }
	[ -f /usr/share/vulkan/explicit_layer.d/VkLayer_khronos_validation.json ] \
		|| { echo "view-shapes-check: the validation layer is missing (package vulkan-validation-layers)" >&2; exit 2; }
	# lavapipe only, no X server (as scene-check.sh --backend vulkan)
	unset DISPLAY WAYLAND_DISPLAY VK_ICD_FILENAMES VK_ADD_DRIVER_FILES VK_INSTANCE_LAYERS VK_LOADER_LAYERS_ENABLE GALE_VK_ALLOW_GPU
	export VK_DRIVER_FILES="$LAVAPIPE"
	export VK_LOADER_LAYERS_DISABLE='~implicit~'
	export VK_KHRONOS_VALIDATION_VALIDATE_SYNC=true
	export LP_NUM_THREADS=${LP_NUM_THREADS:-4}
	RUN_OPTIONS=(-Dgale.debug=true -Dgale.backend=vulkan -Dgale.window=headless -Dgale.vk.device=cpu -Dgale.vk.windowSamples=1 -Dgale.vk.pipelineCache=off)
	DEVICE_LINE=VK_DEVICE
fi

LOG="$OUT/$MODE.log"
HOME_DIR="$OUT/home"
rm -rf "$HOME_DIR" "$OUT/$MODE"
mkdir -p "$HOME_DIR" "$OUT/$MODE"
setsid timeout -k 5 "$TIMEOUT" "$JAVA" -Xmx1g --enable-native-access=ALL-UNNAMED -Djava.awt.headless=true -Duser.home="$HOME_DIR" -Duser.language=en -Duser.country=US \
	-Duser.timezone=UTC -Dfile.encoding=UTF-8 -Dsun.jnu.encoding=UTF-8 -Dsun.java2d.uiScale=1 "${RUN_OPTIONS[@]}" ${CHECK_JAVA_OPTIONS:-} \
	-cp "target/test-classes:target/classes:$(cat target/cp-test.txt)" \
	org.atriasoft.ege.scenecheck.ViewShapesCheckRun "$OUT/$MODE" "${RUN_OPTIONS[@]}" > "$LOG" 2>&1 &
RUN_PID=$!
wait "$RUN_PID"
STATUS=$?
kill -- "-$RUN_PID" 2> /dev/null
RUN_PID=
if [ "$STATUS" -ne 0 ] || ! grep -q '^view-shapes-check-run: PASS' "$LOG"; then
	echo "FAIL     the check ended with the status $STATUS (see $LOG)"
	grep -m5 'FAIL\|Exception' "$LOG"
	exit 1
fi
if ! grep -q "^view-shapes-check-run: $DEVICE_LINE=.*llvmpipe" "$LOG"; then
	echo "FAIL     not drawn by llvmpipe: $(grep -m1 "^view-shapes-check-run: $DEVICE_LINE=" "$LOG" || echo "no $DEVICE_LINE line") (see $LOG)"
	exit 1
fi
if grep -q 'ERROR' "$LOG"; then
	echo "FAIL     errors in $LOG: $(grep -m1 'ERROR' "$LOG" | cut -c1-200)"
	exit 1
fi

cases=0
if [ "$MODE" = vulkan ]; then
	if ! grep -q 'validation layer on' "$LOG" || ! grep -q '^validation: 0 message' "$LOG"; then
		echo "FAIL     validation messages, or no validation layer (see $LOG)"
		exit 1
	fi
fi
while read -r _ _ name drawn; do
	cases=$((cases + 1))
	echo "PASS     $name: ${drawn#drawn=}"
done < <(grep '^view-shapes-check: CASE ' "$LOG")
[ "$cases" -gt 0 ] || { echo "FAIL     no case in $LOG"; exit 1; }
if [ "$MODE" = vulkan ]; then
	echo "PASS     $cases cases drawn through ViewShapes on lavapipe, 0 validation message (the layer and its synchronization validation on)"
else
	echo "PASS     $cases cases drawn through ViewShapes, stable and visible; pictures in $OUT/$MODE"
fi
exit 0
