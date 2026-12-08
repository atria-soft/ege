#!/usr/bin/env bash
# The equivalence check of ViewShapes against the facade's ResourceColored3DObject (lot R4.6b of gale/doc/RENDER_R4_EDITORS.md):
# one case for each shape the editors draw (lines, boxes in lines, planes, spheres, cylinders, cones, capsules, boxes, triangles,
# checker meshes), drawn over a terrain the render API draws, once through the facade and once through ViewShapes in the scope of a
# view (src/test/org/atriasoft/ege/scenecheck/ViewShapesCheck*), and the pixels apart counted.
#
#   tools/view-shapes-check.sh [compare]    OpenGL (llvmpipe, a virtual X server of its own): the two ways, four variants of each case:
#                                           full (terrain and shapes), nodepth (the shapes drawn with no depth test), only (the shapes
#                                           alone over the background) and lifted (the shapes 0.01 nearer the camera). Bounds below
#   tools/view-shapes-check.sh vulkan       ViewShapes alone on lavapipe, without a window and without X, under the validation layer
#                                           (with its synchronization validation): every case drawn, 0 validation message from the
#                                           instance to its destruction
#
# The class contact (gale/doc/RENDER_R4_EDITORS.md section 3.4): the facade's projection has its depth in [-1, 1] and the render API's in
# [0, 1] (ClipSpace.zeroToOne); where two surfaces (a shape and the terrain, a shape and its own doubled band) are at a rounding of the
# depth from each other, the side a pixel takes may differ.
#
# The rest of the contact class, measured (CONTACT_MAX below: the exact counts of llvmpipe; GAP_MAX): the `full` variant differs by a few
# pixels, each of them a tie: the frontmost surface that writes depth and another surface, or a shape and the terrain, are at most GAP_MAX
# levels of the 24-bit depth buffer apart (computed on the CPU in double precision, DepthGap; a tie between two surfaces behind the visible
# one does not count), or, with no terrain drawn, a shape ties with itself (the doubled first band of the sphere and the capsule, kept:
# the pixel also differs in `only`, counted as `self`). The facade is given the state FacadeHandOff.give leaves (blend on, depth test
# off) before each case. Every case but the `inherit_` ones is preceded by a translucent triangle of no area, which makes the facade turn
# the blend off, as any translucent draw does: what is compared is the shape. The `inherit_` cases have no such draw and show the state a
# first draw inherits (the shader writes the alpha 0.3, so an opaque colour is drawn at 30 % by the facade): INHERIT_EXPECT below. The `nodepth` variant (the shapes drawn with no depth test, in the same order) is at 0 pixel
# for every case (coverage, colour and blend are the same: the depth range is the only difference). The `only` and `lifted` variants
# are printed: `only` differs where a shape overlaps itself (the first band of a sphere or a capsule is drawn twice, mirrored), `lifted`
# where a shape crosses the terrain or a one-pixel line lies at a grazing angle on it. A picture of each case, the red differences and
# the crops (8 times larger around the pixels that differ, facade | ViewShapes | differences) go to OUTDIR/compare.
#
# OUTDIR (default target/view-shapes-check), CHECK_TIMEOUT (default 300 s), GALE_VK_ICD (the lavapipe ICD file).
# Heavy: run it as `lourd -c tools/view-shapes-check.sh`, its output in a file. Needs the test classes (mvn -o test-compile).
# Exit status: 0 when every bound held, 1 otherwise, 2 for a wrong use or a missing tool.
set -u

MODE=${1:-compare}
case "$MODE" in
	compare | vulkan) ;;
	*)
		sed -n '2,33p' "$0" | sed 's/^# \{0,1\}//'
		exit 2
		;;
esac

# The class contact: for each case, the most pixels of the variant full that may differ (the cases that are not here: 0), measured on
# llvmpipe. The levels are not bounded: a pixel that takes the other side is a whole colour apart.
declare -A CONTACT_MAX=()
CONTACT_MAX[lines_on_ground]=2
CONTACT_MAX[cube_line]=9
CONTACT_MAX[water_flat]=21606
CONTACT_MAX[draw_written]=4
CONTACT_MAX[sphere_buried]=6
CONTACT_MAX[disc_coplanar]=497
CONTACT_MAX[capsule]=1
CONTACT_MAX[square]=6
CONTACT_MAX[triangles_coplanar]=195
CONTACT_MAX[session]=7
# The cases of the blend a first facade draw inherits (gale/doc/RENDER_R4_EDITORS.md section 7, R4.6b corrections), whose variants differ by
# exactly these pixels, "full nodepth": an opaque first draw is 30 % in the facade and 100 % in ViewShapes. Not in the table: 0.
declare -A INHERIT_EXPECT=()
INHERIT_EXPECT[inherit_opaque_first]="11620 11620"
INHERIT_EXPECT[inherit_order]="4324 4667"
# the depth, in levels of a 24-bit buffer, that two surfaces may be apart at a pixel that took another side: the rounding of the two
# projections (measured: 20.5 at most, on the corners of the box in lines where two edges and the ground meet)
GAP_MAX=32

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

if [ "$MODE" = compare ]; then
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
	RUN_OPTIONS=()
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
setsid timeout -k 5 "$TIMEOUT" "$JAVA" -Xmx1g --enable-native-access=ALL-UNNAMED -Duser.home="$HOME_DIR" -Duser.language=en -Duser.country=US \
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

failed=0
cases=0
if [ "$MODE" = vulkan ]; then
	if ! grep -q 'validation layer on' "$LOG" || ! grep -q '^validation: 0 message' "$LOG"; then
		echo "FAIL     validation messages, or no validation layer (see $LOG)"
		exit 1
	fi
	while read -r _ _ name rest; do
		cases=$((cases + 1))
	done < <(grep '^view-shapes-check: CASE ' "$LOG")
	echo "PASS     $cases cases drawn through ViewShapes on lavapipe, 0 validation message (the layer and its synchronization validation on)"
	exit 0
fi

# crop_of NAME FULL: the facade's picture, the view shapes' and the differences (red) around the pixels that differ, 8 times larger
crop_of() {
	local box x0 y0 x1 y1 w h dir="$OUT/$MODE"
	box=${2##*bbox=}
	IFS=, read -r x0 y0 x1 y1 <<< "$box"
	x0=$((x0 > 12 ? x0 - 12 : 0))
	y0=$((y0 > 12 ? y0 - 12 : 0))
	w=$((x1 - x0 + 13))
	h=$((y1 - y0 + 13))
	# a wide area is shown whole at the size it has
	local scale=800%
	[ "$w" -le 80 ] || scale=100%
	mkdir -p "$dir/crops"
	magick \( "$dir/$1-facade.png" -crop "${w}x${h}+${x0}+${y0}" +repage -filter point -resize $scale \) \
		\( "$dir/$1-shapes.png" -crop "${w}x${h}+${x0}+${y0}" +repage -filter point -resize $scale \) \
		\( "$dir/$1-diff.png" -crop "${w}x${h}+${x0}+${y0}" +repage -filter point -resize $scale \) +append "$dir/crops/$1.png" 2> /dev/null
}

# the numbers of a variant: "0px" or "N px/L levels/bbox=..."
pixels_of() { local v=${1%%px*}; echo "${v:-0}"; }
while read -r _ _ name full only lifted nodepth gap; do
	cases=$((cases + 1))
	full=${full#full=}
	only=${only#only=}
	lifted=${lifted#lifted=}
	nodepth=${nodepth#nodepth=}
	full_px=$(pixels_of "$full")
	max=${CONTACT_MAX[$name]:-0}
	verdict=PASS
	gap_levels=${gap#gap=}
	gap_levels=${gap_levels%%levels*}
	alone=${gap##*alone=}
	if [[ "$name" == inherit_* ]]; then
		read -r want_full want_nodepth <<< "${INHERIT_EXPECT[$name]:-0 0}"
		verdict=PASS
		if [ "$full_px" -ne "$want_full" ] || [ "$(pixels_of "$nodepth")" -ne "$want_nodepth" ]; then
			verdict=FAIL
			failed=1
		fi
		echo "$verdict     $name: full $full (inherited blend, expected $want_full), nodepth $nodepth (expected $want_nodepth), only $only, lifted $lifted"
		continue
	fi
	# nodepth: nothing tests, so nothing is left for a depth range to decide: 0 pixel whatever the case. only: no terrain to tie with
	# (a shape that overlaps itself, the sphere's first band, may still tie with itself: bounded by the same table)
	if [ "$(pixels_of "$nodepth")" -ne 0 ] || [ "$full_px" -gt "$max" ]; then
		verdict=FAIL
		failed=1
	fi
	# a pixel that took another side must be a depth tie: two surfaces that decide it at most GAP_MAX levels apart there (or a shape
	# with itself where it doubles, which also differs with no terrain)
	if [ "$full_px" -ne 0 ] && { [ -z "$gap" ] || [ "${alone:-1}" -ne 0 ] || [ "$(awk -v g="$gap_levels" -v m="$GAP_MAX" 'BEGIN { print (g <= m) ? 0 : 1 }')" -ne 0 ]; }; then
		verdict=FAIL
		failed=1
	fi
	if [ "$full_px" -ne 0 ]; then
		crop_of "$name" "$full"
	fi
	class="0 px"
	[ "$full_px" -eq 0 ] || class="contact"
	echo "$verdict     $name: full $full ($class, at most $max), nodepth $nodepth, only $only, lifted $lifted${gap:+, depth gap $gap}"
done < <(grep '^view-shapes-check: CASE ' "$LOG")
[ "$cases" -gt 0 ] || { echo "FAIL     no case in $LOG"; exit 1; }
echo "$cases cases; pictures and differences in $OUT/$MODE"
exit $failed
