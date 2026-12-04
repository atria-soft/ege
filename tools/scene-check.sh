#!/usr/bin/env bash
# The picture net of ege (gale/doc/RENDER_R4.md section 5.1): fixed scenes of ege drawn by a gale application without ewol
# (src/test/org/atriasoft/ege/scenecheck, run through Gale.run), each captured to a PNG. The pictures of dementia's reference
# images do not see ege's skybox, post-process, textured materials or debug views: these do.
#
#   tools/scene-check.sh record  [SCENE...]   draws each scene twice, requires the two pictures equal (0 pixel, whatever
#                                             SCENE_FUZZ), and writes it into the reference folder (committed)
#   tools/scene-check.sh compare [SCENE...]   draws each scene into OUTDIR and compares it with its reference: PASS or FAIL
#                                             per scene, a diff image on failure
#   tools/scene-check.sh selftest             checks the count of different pixels on synthetic pictures (ImageMagick alone)
#
# Scenes (without SCENE, all): materials skybox postprocess debug. They are drawn in a window of 640x360 (960x540 for debug) in their own virtual
# X server (Xvfb, picked with -displayfd: safe in parallel) with the software OpenGL of Mesa (llvmpipe): the same pictures on
# every machine. Programs: the legacy ones of the samples of ege (src/testResources/resources/sceneCheck). The Vulkan mode
# (--backend vulkan, headless, lavapipe, one tolerance per scene) comes with lot R4.3h of the doc.
# A scene that is not drawn by llvmpipe (the GL_RENDERER line of its log) fails: the references are its pixels.
# A pixel differs when one of its channels (red, green, blue, alpha) differs by more than SCENE_FUZZ % of the range of a
# channel; each counts once, however far apart. Not compare -metric AE: ImageMagick 7 weighs each pixel by its difference
# there (20 pixels one level apart give 0.026), which hid such pixels until 2026-12-04. The diff image is the reference
# faded, the different pixels in red. Prints the largest difference of a channel too, in levels of 8 bits.
# Needs a build of the module with its test classes (mvn -o test-compile), Xvfb and ImageMagick 7 (magick).
# Exit status: 0 when every scene passed (or was recorded), 1 otherwise, 2 for a wrong use or a missing tool.
#
# Environment:
#   REF_DIR=DIR       the reference folder (default tools/scene-check, in the repository: they are committed)
#   OUTDIR=DIR        where the scenes are drawn, with the logs and the diff images (default target/scene-check)
#   SCENE_FUZZ=N      percent of the range of a channel a channel may differ by and the pixel stay the same (default 0: a
#                     difference of one level counts)
#   SCENE_MAX_PIXELS=N  number of different pixels a scene may have and still pass (default 0)
#   SCENE_TIMEOUT=S   seconds a scene may take before it is killed (default 120)
#   SCENE_SHADERS=D   the dialect of the programs of the scenes: legacy (default, the ones the samples use) or native (their
#                     #version 450 twins, src/testResources/resources/sceneCheck/data/*Native.*): the same references, 0 pixel
# Heavy: run it as `lourd -c tools/scene-check.sh compare`, its output in a file.
set -u

MODE=${1:-}
case "$MODE" in
	record | compare | selftest) shift ;;
	*)
		sed -n '2,33p' "$0" | sed 's/^# \{0,1\}//'
		exit 2
		;;
esac

# differ REFERENCE CURRENT DIFF: prints "COUNT LEVELS". COUNT is the number of pixels of which a channel (red, green, blue or
# alpha) differs by more than FUZZ % of the range of a channel, each pixel counted once however far apart; LEVELS is the
# largest difference of a channel, in levels of 8 bits. Writes DIFF (the reference faded, the different pixels in red).
# Returns 1 with the reason when the two pictures cannot be compared (unreadable, not the same size).
# Each picture is read as red, green, blue and alpha (a grey picture as red = green = blue, no alpha as opaque), its four
# channels side by side; the difference of the two is cut back into four, whose maximum is the largest difference of a
# channel of each pixel; the threshold keeps the pixels above the fuzz, the mean of the mask times the area counts them.
differ() {
	local sizes out count levels
	sizes=$(magick identify -format '%wx%h ' "$1" "$2" 2>&1) || { echo "cannot compare: $(head -1 <<< "$sizes")"; return 1; }
	read -r -a sizes <<< "$sizes"
	if [ ${#sizes[@]} -ne 2 ] || [ "${sizes[0]}" != "${sizes[1]}" ]; then
		echo "cannot compare: the pictures are ${sizes[*]}"
		return 1
	fi
	out=$(magick \( "$1" -colorspace sRGB -alpha set -separate +append \) \
		\( "$2" -colorspace sRGB -alpha set -separate +append \) \
		-compose difference -composite -crop 4x1@ +repage -evaluate-sequence max -precision 16 \
		-format 'levels=%[fx:round(maxima*255)]\n' -write info: \
		-threshold "$FUZZ%" -format 'count=%[fx:round(mean*w*h)]\n' -write info: \
		-background red -alpha shape \( "$1" -colorspace sRGB -alpha off -fill white -colorize 75% \) +swap \
		-compose over -composite "$3" 2>&1) || { echo "cannot compare: $(head -1 <<< "$out")"; return 1; }
	count=$(sed -n 's/^count=\([0-9][0-9]*\)$/\1/p' <<< "$out")
	levels=$(sed -n 's/^levels=\([0-9][0-9]*\)$/\1/p' <<< "$out")
	if [ -z "$count" ] || [ -z "$levels" ]; then
		echo "cannot compare: $(head -1 <<< "$out")"
		return 1
	fi
	echo "$count $levels"
}

# selftest: differ on synthetic pictures; 0 when every count is right.
selftest() {
	local dir failed=0 points=() i
	dir=$(mktemp -d) || return 2
	# selftest_case NAME FUZZ REFERENCE CURRENT EXPECTED: EXPECTED is "COUNT LEVELS", or "cannot" for a refusal
	selftest_case() {
		local got
		FUZZ=$2
		got=$(differ "$dir/$3" "$dir/$4" "$dir/diff.png")
		if [ "$got" = "$5" ] || { [ "$5" = cannot ] && [[ "$got" == "cannot compare: "* ]]; }; then
			echo "ok    $1, fuzz $2%: $got"
		else
			echo "FAIL  $1, fuzz $2%: '$got', expected '$5'"
			failed=1
		fi
	}
	for i in $(seq 0 19); do points+=("point $i,3"); done
	(
		cd "$dir" || exit 1
		magick -size 64x32 xc:'#0080FE' base.png
		# 20 pixels one level apart in red: compare -metric AE says 0.026
		magick base.png +antialias -fill '#0180FE' -draw "${points[*]}" red1.png
		# 7 pixels 255 levels apart in red
		magick base.png +antialias -fill '#FF80FE' -draw 'point 1,1 point 2,2 point 3,3 point 4,4 point 5,5 point 6,6 point 7,7' red255.png
		# 3 pixels 5 levels apart in green (1.96 %), 4 pixels 6 levels apart (2.35 %)
		magick base.png +antialias -fill '#0085FE' -draw 'point 10,10 point 11,10 point 12,10' \
			-fill '#0086FE' -draw 'point 10,12 point 11,12 point 12,12 point 13,12' green56.png
		# one pixel one level apart in red, green and blue
		magick base.png +antialias -fill '#0181FF' -draw 'point 30,30' rgb1.png
		# alpha 128 everywhere, then 5 pixels at 129: the colour channels the same
		magick -size 64x32 xc:'#808080' alpha128.png
		magick alpha128.png +antialias -fill '#818181' -draw 'point 0,0 point 1,0 point 2,0 point 3,0 point 4,0' alpha129.png
		magick base.png alpha128.png -alpha off -compose CopyAlpha -composite translucent.png
		magick base.png alpha129.png -alpha off -compose CopyAlpha -composite translucent5.png
		# a grey picture and the same grey in red, green and blue; 2 pixels one level apart
		magick -size 64x32 xc:'#808080' -type grayscale grey.png
		magick -size 64x32 xc:'#808080' -type truecolor greyrgb.png
		magick grey.png +antialias -fill '#818181' -draw 'point 0,0 point 5,5' -type grayscale grey2.png
		magick -size 63x32 xc:'#0080FE' narrow.png
		# more pixels than six digits: all of them one level apart
		magick -size 1500x1000 xc:'#0080FE' wide.png
		magick -size 1500x1000 xc:'#0080FF' wide1.png
	) || { echo "FAIL  the synthetic pictures could not be made"; rm -rf "$dir"; return 1; }
	selftest_case "the same picture" 0 base.png base.png "0 0"
	selftest_case "20 pixels 1 level apart" 0 base.png red1.png "20 1"
	selftest_case "20 pixels 1 level apart" 2 base.png red1.png "0 1"
	selftest_case "7 pixels 255 levels apart" 0 base.png red255.png "7 255"
	selftest_case "7 pixels 255 levels apart" 2 base.png red255.png "7 255"
	selftest_case "3 pixels 5 levels and 4 pixels 6 levels apart" 0 base.png green56.png "7 6"
	selftest_case "3 pixels 5 levels and 4 pixels 6 levels apart" 2 base.png green56.png "4 6"
	selftest_case "1 pixel 1 level apart in 3 channels" 0 base.png rgb1.png "1 1"
	selftest_case "5 pixels 1 level apart in alpha" 0 translucent.png translucent5.png "5 1"
	selftest_case "5 pixels 1 level apart in alpha" 2 translucent.png translucent5.png "0 1"
	selftest_case "opaque against alpha 128" 0 base.png translucent.png "2048 127"
	selftest_case "a grey picture against the same in colour" 0 grey.png greyrgb.png "0 0"
	selftest_case "a grey picture, 2 pixels 1 level apart" 0 grey2.png greyrgb.png "2 1"
	selftest_case "1500000 pixels 1 level apart" 0 wide.png wide1.png "1500000 1"
	selftest_case "pictures of two sizes" 0 base.png narrow.png cannot
	selftest_case "a missing picture" 0 base.png missing.png cannot
	# the diff image: red where the pixels differ, the faded reference elsewhere
	FUZZ=0
	differ "$dir/base.png" "$dir/red1.png" "$dir/diff.png" > /dev/null
	i=$(magick "$dir/diff.png" -format '%[fx:p{0,3}.r==1 && p{0,3}.g==0 && p{0,3}.b==0 && p{20,3}.g>0.5 ? 1 : 0]' info: 2>&1)
	if [ "$i" = 1 ]; then echo "ok    the diff image"; else echo "FAIL  the diff image ($i)"; failed=1; fi
	rm -rf "$dir"
	[ "$failed" -eq 0 ] && echo "selftest: every count is right" || echo "selftest: FAILED"
	return "$failed"
}

command -v magick > /dev/null || { echo "scene-check: 'magick' (ImageMagick 7) is not installed" >&2; exit 2; }
if [ "$MODE" = selftest ]; then
	selftest
	exit $?
fi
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
command -v Xvfb > /dev/null || { echo "scene-check: 'Xvfb' is not installed" >&2; exit 2; }

cd "$(dirname "$0")/.." || exit 2
[ -n "${JAVA_HOME:-}" ] || . ../.island/manifest/java-home.sh
FUZZ=${SCENE_FUZZ:-0}
MAX_PIXELS=${SCENE_MAX_PIXELS:-0}
[[ "$FUZZ" =~ ^[0-9]+(\.[0-9]+)?$ ]] || { echo "scene-check: SCENE_FUZZ is a percent, not '$FUZZ'" >&2; exit 2; }
[[ "$MAX_PIXELS" =~ ^[0-9]+$ ]] || { echo "scene-check: SCENE_MAX_PIXELS is a whole number, not '$MAX_PIXELS'" >&2; exit 2; }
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

failed=0
for scene in "${SCENES[@]}"; do
	if [ "$MODE" = record ]; then
		# Drawn twice aside: the committed reference stays until two equal pictures exist.
		first="$OUT/recorded-$scene-1.png"
		second="$OUT/recorded-$scene-2.png"
		if draw "$scene" "$first" && draw "$scene" "$second"; then
			# equal: not one pixel apart, whatever the fuzz
			result=$(FUZZ=0 differ "$first" "$second" "$OUT/diff-recorded-$scene.png") || { echo "FAIL     $scene ($result)"; failed=1; continue; }
			read -r count levels <<< "$result"
			if [ "$count" -ne 0 ]; then
				echo "FAIL     $scene (not recorded: two runs differ by $count pixels, up to $levels levels, see $OUT/diff-recorded-$scene.png)"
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
	if ! result=$(differ "$reference" "$current" "$diff"); then
		echo "FAIL     $scene ($result)"
		failed=1
		continue
	fi
	read -r count levels <<< "$result"
	if [ "$count" -le "$MAX_PIXELS" ]; then
		echo "PASS     $scene ($count pixels differ, at most $MAX_PIXELS, fuzz ${FUZZ}%; largest difference $levels levels)"
		rm -f "$diff"
	else
		echo "FAIL     $scene ($count pixels differ, at most $MAX_PIXELS, fuzz ${FUZZ}%; largest difference $levels levels): $diff"
		failed=1
	fi
done
exit $failed
