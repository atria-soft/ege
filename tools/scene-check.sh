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
#   tools/scene-check.sh compare --backend vulkan [SCENE...]
#                                             draws each scene on the Vulkan device of lavapipe, without a window and without
#                                             X, and compares it with its OpenGL reference within the tolerance of the scene
#
# Scenes (without SCENE, all): materials skybox postprocess debug widget widgetoff. They are drawn in a window of 640x360 (960x540 for debug), the SDL3 window
# with its OpenGL context since lot S5.3 (gale/doc/SDL_S5.md), in their own virtual
# X server (Xvfb, picked with -displayfd: safe in parallel) with the software OpenGL of Mesa (llvmpipe): the same pictures on
# every machine. Programs: the legacy ones of the samples of ege (src/testResources/resources/sceneCheck).
# widget (lot R4.2a of gale/doc/RENDER_R4_EWOL.md) is the one scene drawn through ewol: an Ege3DSceneWidget at the bottom left of a window of ewol,
# a panel to its right, a label over the view (SceneCheckWidgetRun); it draws the picture twice in its run and requires the two equal.
# widgetoff (lot R4.2g) is the same widget away from every corner of a larger window (a panel on its left, a bar under it): its view must
# be the one of widget, cropped (compare checks it: the 3D widget used to ignore its own origin). Both are compared on Vulkan too.
# A scene that is not drawn by llvmpipe (the GL_RENDERER line of its log) fails: the references are its pixels.
# --backend vulkan (lot R4.3h, gale/doc/RENDER_R4.md section 3.9): the native programs (a Vulkan device loads no legacy one),
# -Dgale.backend=vulkan -Dgale.window=headless on lavapipe only (VK_DRIVER_FILES, implicit layers off: never a real GPU, as
# gale's tools/render-api-check.sh --backend vulkan), with the window of 1 sample (-Dgale.vk.windowSamples=1: the GL window of
# Xvfb has 1), under -Dgale.debug=true (the validation layer with its synchronization validation: 0 message required, from the
# instance to its destruction) then without (the same picture required, to the pixel), compared with the OpenGL reference
# region by region (VULKAN_REGIONS, VULKAN_REST: masks for what the two drivers draw differently, a histogram cap for the rest);
# then with the default 4 samples, debug and not, compared with the 1-sample picture within VULKAN_4_SAMPLES (at most and at
# least: a picture of 4 samples that is the one of 1 sample fails, and so does a log that does not say 4 samples). The pictures
# go to OUTDIR/vulkan-s1-true, -s1-false, -s4-true, -s4-false. Only compare: the references are OpenGL's. A scene whose log has
# no VK_DEVICE=...llvmpipe line (lavapipe's name) fails.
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
#                     #version 450 twins, src/testResources/resources/sceneCheck/data/*Native.*): the same references, 0 pixel;
#                     native only with --backend vulkan
#   GALE_VK_ICD=FILE  the lavapipe ICD file (default /usr/share/vulkan/icd.d/lvp_icd.json), --backend vulkan
# Heavy: run it as `lourd -c tools/scene-check.sh compare`, its output in a file.
set -u

MODE=${1:-}
case "$MODE" in
	record | compare | selftest) shift ;;
	*)
		sed -n '2,50p' "$0" | sed 's/^# \{0,1\}//'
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

# diffmap REFERENCE CURRENT FILE: writes FILE (a MIFF picture of floats) of which each pixel is the largest difference of a
# channel of the two pictures, from 0 to 1 (levels / 255): what differ measures, kept to count the pixels by region.
# Returns 1 with the reason when the two pictures cannot be compared.
diffmap() {
	local sizes out
	sizes=$(magick identify -format '%wx%h ' "$1" "$2" 2>&1) || { echo "cannot compare: $(head -1 <<< "$sizes")"; return 1; }
	read -r -a sizes <<< "$sizes"
	if [ ${#sizes[@]} -ne 2 ] || [ "${sizes[0]}" != "${sizes[1]}" ]; then
		echo "cannot compare: the pictures are ${sizes[*]}"
		return 1
	fi
	out=$(magick \( "$1" -colorspace sRGB -alpha set -separate +append \) \
		\( "$2" -colorspace sRGB -alpha set -separate +append \) \
		-compose difference -composite -crop 4x1@ +repage -evaluate-sequence max "miff:$3" 2>&1) || { echo "cannot compare: $(head -1 <<< "$out")"; return 1; }
}

# pixels_at_least MAP MASK LEVELS: how many pixels of the white of MASK differ by at least LEVELS levels in MAP (diffmap)
pixels_at_least() {
	magick "$1" "$2" -compose multiply -composite -threshold "$(awk -v levels="$3" 'BEGIN { printf "%.6f", (levels - 0.5) / 255 * 100 }')%" \
		-format '%[fx:round(mean*w*h)]' info:
}

# largest_in MAP MASK: the largest difference, in levels, in the white of MASK
largest_in() {
	magick "$1" "$2" -compose multiply -composite -format '%[fx:round(maxima*255)]' info:
}

# region_mask KIND ARGS REFERENCE CURRENT FILE: writes FILE (8-bit grey), white inside the region:
#   rect X0,Y0,X1,Y1/X0,Y0,X1,Y1   the rectangles, corners included (pixels, origin at the top left)
#   colors R,G,B/R,G,B the pixels that have one of these exact colours (0 to 255) in the reference or in the current picture,
#                      and their eight neighbours: the thin lines a driver draws one pixel apart
region_mask() {
	local kind=$1 args=$2 reference=$3 current=$4 file=$5 size x0 y0 x1 y1 rectangle picture color r g b
	size=$(magick identify -format '%wx%h' "$reference") || return 1
	case "$kind" in
		rect)
			magick -size "$size" xc:black -colorspace Gray -depth 8 "$file" || return 1
			for rectangle in ${args//\// }; do
				IFS=, read -r x0 y0 x1 y1 <<< "$rectangle"
				magick "$file" -fill white -draw "rectangle $x0,$y0 $x1,$y1" -depth 8 "$file" || return 1
			done
			;;
		colors)
			magick -size "$size" xc:black -colorspace Gray -depth 8 "$file" || return 1
			for picture in "$reference" "$current"; do
				for color in ${args//\// }; do
					IFS=, read -r r g b <<< "$color"
					magick "$picture" -colorspace sRGB -alpha off \
						-fx "(abs(r*255-$r)<0.5 && abs(g*255-$g)<0.5 && abs(b*255-$b)<0.5) ? 1 : 0" -colorspace Gray "$file" \
						-compose lighten -composite -depth 8 "$file" || return 1
				done
			done
			magick "$file" -morphology dilate square:1 "$file" || return 1
			;;
		*)
			echo "unknown region kind '$kind'" >&2
			return 1
			;;
	esac
}

# within_regions NAME REFERENCE CURRENT REGIONS REST: compares two pictures (fuzz 0) by region; 0 when every region and the rest
# hold. Prints PASS or FAIL with the counts, the diff image beside CURRENT on failure.
#   REGIONS  "NAME|KIND|ARGS|PIXELS|LEVELS;..." (region_mask): at most PIXELS pixels of the region differ at all, by at most
#            LEVELS levels. A pixel belongs to the first region that holds it; what no region holds is the rest.
#   REST     "N1 N2 N3 N6 N11 [N35]": outside the regions, at most N1 pixels differ by 1 level or more, N2 by 2 or more, N3 by 3 or
#            more, N6 by 6 or more, N11 by 11 or more (a histogram cap: a few pixels of one level above the common ones); N35 (by 35
#            or more) is optional, without it the bucket of 11 levels is open: a pixel at 255 would pass
within_regions() {
	local name=$1 reference=$2 current=$3 regions=$4 rest=$5 work map remaining raw mask diff size result
	local list=() caps=() thresholds=(1 2 3 6 11 35) region rname kind args pixels levels count largest i status=0 summary=""
	diff="${current%.png}-diff.png"
	rm -f "$diff"
	work=$(mktemp -d) || return 2
	map="$work/map.miff"
	if ! result=$(diffmap "$reference" "$current" "$map"); then
		echo "FAIL     $name ($result)"
		rm -rf "$work"
		return 1
	fi
	remaining="$work/remaining.png"
	raw="$work/raw.png"
	mask="$work/mask.png"
	size=$(magick identify -format '%wx%h' "$reference")
	magick -size "$size" xc:white -colorspace Gray -depth 8 "$remaining"
	IFS=';' read -r -a list <<< "$regions"
	for region in "${list[@]}"; do
		[ -n "$region" ] || continue
		IFS='|' read -r rname kind args pixels levels <<< "$region"
		if ! region_mask "$kind" "$args" "$reference" "$current" "$raw"; then
			echo "FAIL     $name (the region $rname could not be made)"
			rm -rf "$work"
			return 1
		fi
		magick "$remaining" "$raw" -compose multiply -composite "$mask"
		count=$(pixels_at_least "$map" "$mask" 1)
		largest=$(largest_in "$map" "$mask")
		summary+="$rname $count/$pixels px, largest $largest/$levels; "
		if [ "$count" -gt "$pixels" ] || [ "$largest" -gt "$levels" ]; then
			summary+="[$rname OVER] "
			status=1
		fi
		magick "$remaining" \( "$raw" -negate \) -compose multiply -composite "$remaining"
	done
	read -r -a caps <<< "$rest"
	summary+="outside: "
	for i in "${!thresholds[@]}"; do
		[ -n "${caps[$i]:-}" ] || continue
		count=$(pixels_at_least "$map" "$remaining" "${thresholds[$i]}")
		summary+=">=${thresholds[$i]} level $count/${caps[$i]}, "
		if [ "$count" -gt "${caps[$i]}" ]; then
			summary+="[>=${thresholds[$i]} OVER] "
			status=1
		fi
	done
	summary=${summary%, }
	rm -rf "$work"
	if [ "$status" -eq 0 ]; then
		echo "PASS     $name ($summary)"
		return 0
	fi
	FUZZ=0 differ "$reference" "$current" "$diff" > /dev/null
	echo "FAIL     $name ($summary): $diff"
	return 1
}

# tolerance SCENE RULE...: "PIXELS LEVELS LEAST" of the rule of SCENE (SCENE:PIXELS:LEVELS:LEAST), "0 0 0" without one
tolerance() {
	local scene=$1 rule fields
	shift
	for rule in "$@"; do
		if [ "${rule%%:*}" = "$scene" ]; then
			IFS=: read -r -a fields <<< "$rule"
			echo "${fields[1]} ${fields[2]} ${fields[3]:-0}"
			return
		fi
	done
	echo "0 0 0"
}

# within NAME REFERENCE CURRENT PIXELS LEVELS [LEAST]: compares two pictures (fuzz 0); 0 when at most PIXELS pixels differ by at
# most LEVELS levels, and at least LEAST pixels differ (0 without it). Prints PASS or FAIL, the diff image beside CURRENT on
# failure.
within() {
	local name=$1 reference=$2 current=$3 pixels=$4 levels=$5 least=${6:-0} result count largest diff
	diff="${current%.png}-diff.png"
	rm -f "$diff"
	if ! result=$(FUZZ=0 differ "$reference" "$current" "$diff"); then
		echo "FAIL     $name ($result)"
		return 1
	fi
	read -r count largest <<< "$result"
	local bounds="at most $pixels"
	[ "$least" -eq 0 ] || bounds="at least $least and at most $pixels"
	if [ "$count" -le "$pixels" ] && [ "$count" -ge "$least" ] && [ "$largest" -le "$levels" ]; then
		echo "PASS     $name ($count pixels differ, $bounds; largest difference $largest levels, at most $levels)"
		rm -f "$diff"
		return 0
	fi
	echo "FAIL     $name ($count pixels differ, $bounds; largest difference $largest levels, at most $levels): $diff"
	return 1
}

# selftest: differ, within and within_regions on synthetic pictures; 0 when every count is right.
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
		# the regions: 3 pixels 100 levels apart inside the rectangle 2,2,5,5; one pixel 2 levels apart, one 10 levels, two 1
		# level apart, all outside it; a red line of 3 pixels, the same line one row down, and a 2-level pixel far from both
		magick base.png +antialias -fill '#6480FE' -draw 'point 3,3 point 4,3 point 4,4' inside.png
		magick base.png +antialias -fill '#0280FE' -draw 'point 20,20' two.png
		magick base.png +antialias -fill '#0A80FE' -draw 'point 20,20' ten.png
		magick base.png +antialias -fill '#0180FE' -draw 'point 20,20 point 22,20' ones.png
		magick base.png +antialias -fill '#FF0000' -draw 'point 10,10 point 11,10 point 12,10' line.png
		magick base.png +antialias -fill '#FF0000' -draw 'point 10,11 point 11,11 point 12,11' line_down.png
		magick line_down.png +antialias -fill '#0280FE' -draw 'point 10,20' line_down_two.png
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
	# selftest_status NAME EXPECTED COMMAND...: EXPECTED is the status (0 or 1) of the command, whose output is shown
	selftest_status() {
		local name=$1 expected=$2 got status
		shift 2
		got=$("$@")
		status=$?
		if [ "$status" -eq "$expected" ]; then
			echo "ok    $name: $got"
		else
			echo "FAIL  $name: status $status, expected $expected: $got"
			failed=1
		fi
	}
	local pic="$dir/cur.png" r="$dir/base.png"
	# regions: a rectangle, histogram caps outside (N1 N2 N3 N6 N11), the same pictures within_regions reads
	local box='box|rect|2,2,5,5|5|255'
	selftest_status "regions, the same picture" 0 within_regions t "$r" "$r" "$box" "0 0 0 0 0"
	cp "$dir/inside.png" "$pic"
	selftest_status "regions, 3 pixels 100 levels apart inside the rectangle (at most 5)" 0 within_regions t "$r" "$pic" "$box" "0 0 0 0 0"
	selftest_status "regions, the same, at most 2 pixels in the rectangle" 1 within_regions t "$r" "$pic" 'box|rect|2,2,5,5|2|255' "0 0 0 0 0"
	selftest_status "regions, the same, at most 50 levels in the rectangle" 1 within_regions t "$r" "$pic" 'box|rect|2,2,5,5|5|50' "0 0 0 0 0"
	selftest_status "regions, the same, without the rectangle (3 pixels at 100 levels outside, 2 allowed)" 1 within_regions t "$r" "$pic" "" "2 2 2 2 2"
	cp "$dir/two.png" "$pic"
	selftest_status "regions, 1 pixel 2 levels apart outside the rectangle, no pixel above 1 level allowed" 1 within_regions t "$r" "$pic" "$box" "9 0 0 0 0"
	selftest_status "regions, the same, 1 pixel at 2 levels allowed" 0 within_regions t "$r" "$pic" "$box" "1 1 0 0 0"
	cp "$dir/ten.png" "$pic"
	selftest_status "regions, 1 pixel 10 levels apart, none at 6 levels or more allowed" 1 within_regions t "$r" "$pic" "$box" "9 9 9 0 0"
	selftest_status "regions, the same, 1 at 6 levels or more allowed, none at 11" 0 within_regions t "$r" "$pic" "$box" "1 1 1 1 0"
	cp "$dir/ones.png" "$pic"
	selftest_status "regions, 2 pixels 1 level apart, 1 allowed" 1 within_regions t "$r" "$pic" "$box" "1 0 0 0 0"
	selftest_status "regions, the same, 2 allowed, none above 1 level" 0 within_regions t "$r" "$pic" "$box" "2 0 0 0 0"
	local line='line|colors|255,0,0|20|255'
	selftest_status "regions, a red line one row down: the colour region holds both rows" 0 within_regions t "$dir/line.png" "$dir/line_down.png" "$line" "0 0 0 0 0"
	selftest_status "regions, the same, a 2-level pixel far from the line" 1 within_regions t "$dir/line.png" "$dir/line_down_two.png" "$line" "9 0 0 0 0"
	selftest_status "regions, the same, that pixel allowed" 0 within_regions t "$dir/line.png" "$dir/line_down_two.png" "$line" "1 1 0 0 0"
	selftest_status "regions, a line that is gone (at most 2 pixels of it may differ)" 1 within_regions t "$dir/line.png" "$r" 'line|colors|255,0,0|2|255' "0 0 0 0 0"
	selftest_status "regions, the same line gone, 6 allowed" 0 within_regions t "$dir/line.png" "$r" 'line|colors|255,0,0|6|255' "0 0 0 0 0"
	selftest_status "regions, a pixel in two regions counts in the first" 0 within_regions t "$r" "$dir/inside.png" 'a|rect|2,2,5,5|5|255;b|rect|0,0,63,31|0|0' "0 0 0 0 0"
	selftest_status "regions, pictures of two sizes" 1 within_regions t "$r" "$dir/narrow.png" "$box" "0 0 0 0 0"
	# within: at most and at least
	selftest_status "within, 20 pixels 1 level apart, at most 30, at least 5" 0 within t "$r" "$dir/red1.png" 30 1 5
	selftest_status "within, the same, at least 25" 1 within t "$r" "$dir/red1.png" 30 1 25
	selftest_status "within, the same picture, at least 5 (4 samples that look like 1)" 1 within t "$r" "$r" 30 1 5
	selftest_status "within, the same picture, no least" 0 within t "$r" "$r" 30 1
	selftest_status "within, 20 pixels, at most 10" 1 within t "$r" "$dir/red1.png" 10 1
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
KNOWN_SCENES="materials skybox postprocess debug widget widgetoff"
# the scenes a Vulkan device draws
VULKAN_SCENES="materials skybox postprocess debug widget widgetoff"
BACKEND=gl
SCENES=()
while [ $# -gt 0 ]; do
	case "$1" in
		--backend) BACKEND=${2:-}; shift 2 || shift ;;
		--backend=*) BACKEND=${1#--backend=}; shift ;;
		*) SCENES+=("$1"); shift ;;
	esac
done
case "$BACKEND" in
	gl) ;;
	vulkan) [ "$MODE" = compare ] || { echo "scene-check: --backend vulkan only compares (the references are OpenGL's)" >&2; exit 2; } ;;
	*) echo "scene-check: unknown backend '$BACKEND' (gl or vulkan)" >&2; exit 2 ;;
esac
# The tolerances of the Vulkan pictures (lavapipe), measured in lot R4.3h and its review (gale/doc/RENDER_R4.md section
# 8.10). The pictures are deterministic: the bulk of pixels at 1 level carries a headroom of about 10 % (another build of
# Mesa filters a few texels differently), the regions a few percent, but the pixels at 2 levels or more are counted as they
# are, with no headroom: each is an individual pixel, and one more of them is a new difference, not a drift.
#
# 1 sample against the OpenGL reference (llvmpipe), fuzz 0, region by region: VULKAN_REGIONS_scene is
# "NAME|KIND|ARGS|PIXELS|LEVELS;..." (within_regions: at most PIXELS pixels of the region differ, by at most LEVELS levels),
# VULKAN_REST_scene is "N1 N2 N3 N6 N11 [N35]" (outside the regions, at most N1 pixels at 1 level or more, N2 at 2 or more, N3 at
# 3 or more, N6 at 6 or more, N11 at 11 or more). Measured, with what each is:
# - everywhere: about 300 pixels at 1 level, scattered (texels the two drivers filter one level apart), and a handful of
#   isolated pixels at 2 to 10 levels on the cracks of the ground texture: at (606, 348), the 10-level pixel of materials and
#   of postprocess, the Vulkan pixel is the colour of its left neighbour exactly (141, 107, 69), the OpenGL one that of its
#   right neighbour (144, 114, 79): the texture coordinate lands on a texel boundary and the drivers pick the texel on
#   either side, the texels there being 10 levels apart (a crack). Not a shadow: the three channels do not change in the same
#   ratio, and such pixels (4 at 2 levels or more) remain with no shadow caster at all in debug.
# - materials: 341 pixels (336 at 1 level, 3 at 2, 1 at 3, 1 at 10), no region: 375 at 1 level or more, 5, 2, 1, 0;
# - postprocess: 291 (289 at 1, 1 at 3, 1 at 10), no region: 320, 2, 2, 1, 0;
# - skybox: 843, of which 755 in the sky band (the seam, y < 90, at most 1 level: the texels at the edges of the faces of the
#   cube map, which Vulkan always filters across the faces and GL never does, GL_TEXTURE_CUBE_MAP_SEAMLESS is never enabled)
#   and 88 on the ground, 4 of them at 2 to 4 levels (ground cracks): the band 830 pixels, 2 levels; outside 100, 4, 2, 0, 0;
# - debug: 2279, of which 1049 on the lines (the red grid, the magenta wireframe, the yellow debug line: lines of one pixel
#   whose rasterization rules differ, the near line of the grid is drawn on row 277 by Vulkan and 278 by OpenGL, and the
#   wireframes lose or gain isolated pixels: up to 221 levels; the region is the pixels of these exact colours in either
#   picture and their neighbours, and a missing line would make about 7000 differing pixels: 1150 pixels), 46 in the
#   thumbnail of the first shadow map (up to 18 levels: the 1-texel lines the grid casts in the map are drawn on neighbouring
#   texels, 0.7 % of them: 55 pixels, 22 levels), 869 in the four bands of shadow on the ground (up to 18 levels: the shadows
#   of the same grid lines, one texel of the map moving a PCF sample: 960 pixels, 20 levels), and 315 outside, of which 12 at 2
#   to 10 levels (ground cracks, and 8 isolated samples of the same thin shadows): 345, 12, 10, 8, 0. The cubes and the ground
#   cast the same shadow map to the texel: with the grid out of the casters, no texel of the three maps is apart by more than
#   64 units of a 24-bit depth, and the bands are gone (section 8.10).
VULKAN_REGIONS_materials=""
VULKAN_REST_materials="375 5 2 1 0"
VULKAN_REGIONS_skybox="seam|rect|0,0,639,89|830|2"
VULKAN_REST_skybox="100 4 2 0 0"
VULKAN_REGIONS_postprocess=""
VULKAN_REST_postprocess="320 2 2 1 0"
VULKAN_REGIONS_debug="lines|colors|255,0,0/255,26,204/255,255,0|1150|255;thumbnail|rect|350,0,949,529|55|22;bands|rect|274,116,296,127/263,138,293,148/116,148,154,166/261,285,313,317|960|20"
VULKAN_REST_debug="345 12 10 8 0"
VULKAN_REGIONS_widget=""
VULKAN_REST_widget="310 1 1 0 0"
VULKAN_REGIONS_widgetoff=""
VULKAN_REST_widgetoff="340 2 2 1 1 0"
# - widget (lot R4.2g, a window of ewol, an Ege3DSceneWidget in it): 281 pixels (280 at 1 level, 1 at 2 and 3), no region, as materials
#   (the same ground and cubes): 310, 1, 1, 0, 0;
# - widgetoff: 307 (the same, plus 1 pixel at 34 levels, a crack of the ground: the pixel of the crop check below), no region: 340, 2, 2,
#   1, 1, and none at 35 levels or more (the bucket of 11 levels is capped by the sixth number: a lost pixel at 255 fails).
# 4 samples against 1: the edges of the geometry, resolved over 4 samples. SCENE:MOST PIXELS:MOST LEVELS:LEAST PIXELS (the
# least is half the measured count: a window that did not get its 4 samples draws the 1-sample picture, 0 pixel apart).
# Measured 1335 / 142 levels (materials), 1071 / 70 (skybox), 971 / 73 (postprocess), 11058 / 202 (debug), 590 / 87 (widget), 588 / 87
# (widgetoff).
VULKAN_4_SAMPLES=(materials:1400:147:667 skybox:1130:75:535 postprocess:1020:78:485 debug:11620:207:5529 widget:650:90:295 widgetoff:650:90:294)
if [ "$BACKEND" = vulkan ]; then
	[ ${#SCENES[@]} -gt 0 ] || read -r -a SCENES <<< "$VULKAN_SCENES"
else
	[ ${#SCENES[@]} -gt 0 ] || read -r -a SCENES <<< "$KNOWN_SCENES"
fi
for scene in "${SCENES[@]}"; do
	if [ "$BACKEND" = vulkan ] && [[ " $VULKAN_SCENES " != *" $scene "* ]]; then
		echo "scene-check: the scene '$scene' is drawn through ewol, which has no Vulkan path yet (scenes on Vulkan: $VULKAN_SCENES)" >&2
		exit 2
	fi
	if ! [[ "$scene" =~ ^[a-z]+$ ]] || [[ " $KNOWN_SCENES " != *" $scene "* ]]; then
		echo "scene-check: unknown scene '$scene' (scenes: $KNOWN_SCENES)" >&2
		exit 2
	fi
done
if [ "$BACKEND" = gl ]; then
	command -v Xvfb > /dev/null || { echo "scene-check: 'Xvfb' is not installed" >&2; exit 2; }
	# the SDL3 window parks the pointer of X outside the window (below), the SDL3 library draws it
	command -v xdotool > /dev/null || { echo "scene-check: 'xdotool' is not installed: it parks the pointer outside the SDL window" >&2; exit 2; }
	ldconfig -p 2> /dev/null | grep -q 'libSDL3\.so\.0' || [ -e /usr/lib/libSDL3.so.0 ] || [ -e /usr/lib64/libSDL3.so.0 ] \
		|| { echo "scene-check: libSDL3.so.0 is missing (package sdl3)" >&2; exit 2; }
else
	ldconfig -p 2> /dev/null | grep -q 'libvulkan\.so\.1' || [ -e /usr/lib/libvulkan.so.1 ] || [ -e /usr/lib64/libvulkan.so.1 ] \
		|| { echo "scene-check: libvulkan.so.1 is missing (package vulkan-icd-loader)" >&2; exit 2; }
	LAVAPIPE=${GALE_VK_ICD:-/usr/share/vulkan/icd.d/lvp_icd.json}
	[ -f "$LAVAPIPE" ] || { echo "scene-check: $LAVAPIPE is missing (package vulkan-swrast)" >&2; exit 2; }
	[[ "$(basename "$LAVAPIPE")" == lvp_icd* ]] || { echo "scene-check: $LAVAPIPE is not lavapipe's ICD: never a real GPU" >&2; exit 2; }
	[ -f /usr/share/vulkan/explicit_layer.d/VkLayer_khronos_validation.json ] \
		|| { echo "scene-check: the validation layer is missing (package vulkan-validation-layers)" >&2; exit 2; }
fi

cd "$(dirname "$0")/.." || exit 2
[ -n "${JAVA_HOME:-}" ] || . ../.island/manifest/java-home.sh
# Nothing of the machine or of the session reaches a picture (the widget scene opens a window of ewol, whose language and user folder
# count): the locale and the language are fixed, the scale of the screen is 1, and no option of the environment is added to the JVM.
export LC_ALL=C.UTF-8 LANG=C.UTF-8 TZ=UTC
unset LANGUAGE GDK_SCALE GDK_DPI_SCALE QT_SCALE_FACTOR QT_AUTO_SCREEN_SCALE_FACTOR J2D_UISCALE JAVA_TOOL_OPTIONS _JAVA_OPTIONS JDK_JAVA_OPTIONS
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
if [ "$BACKEND" = vulkan ]; then
	# a Vulkan device loads native programs only
	[ -z "${SCENE_SHADERS:-}" ] || [ "$SHADERS" = native ] || { echo "scene-check: --backend vulkan draws the native programs only" >&2; exit 2; }
	SHADERS=native
fi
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
if [ "$BACKEND" = gl ]; then
	# Xvfb picks a free display itself and writes its number: safe for parallel runs.
	DISPLAY_FILE=$(mktemp)
	Xvfb -displayfd 3 -screen 0 "1280x720x24" -ac +extension GLX +render -noreset 3> "$DISPLAY_FILE" 2> "$OUT/xvfb.log" &
	XVFB_PID=$!
	for _ in $(seq 50); do
		[ -s "$DISPLAY_FILE" ] && break
		sleep 0.1
	done
	[ -s "$DISPLAY_FILE" ] || { echo "scene-check: Xvfb did not start (see $OUT/xvfb.log)" >&2; exit 2; }
	export DISPLAY=":$(cat "$DISPLAY_FILE")"
	unset WAYLAND_DISPLAY
	# The same pictures on every machine: the software OpenGL of Mesa, never the graphics card.
	export LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe LP_NUM_THREADS=${LP_NUM_THREADS:-4}
	# Nothing of the session of the user is reached (the widget scene opens a window of ewol): no session bus (an address to a socket
	# that does not exist: an unset one would let libdbus launch a daemon), no input method, an empty runtime directory.
	unset XMODIFIERS GTK_IM_MODULE QT_IM_MODULE SDL_IM_MODULE
	mkdir -p "$OUT/xdg" && chmod 700 "$OUT/xdg" && XDG_RUNTIME_DIR=$(cd "$OUT/xdg" && pwd) && export XDG_RUNTIME_DIR
	export DBUS_SESSION_BUS_ADDRESS="unix:path=$XDG_RUNTIME_DIR/nobus" NO_AT_BRIDGE=1
	# The scenes are drawn in the SDL3 window with its own OpenGL context (lot S5.3 of gale/doc/SDL_S5.md; the pictures were recorded in AWT's
	# and are the same to the pixel): SDL's x11 video driver on the same Xvfb, Mesa's vendor files only, and the samples of the AWT canvas
	# the references were drawn with (1: Xvfb gives SDL 4, SCENE_GL_SAMPLES changes it).
	export SDL_VIDEO_DRIVER=x11 SDL_VIDEO_ALLOW_SCREENSAVER=1 __GLX_VENDOR_LIBRARY_NAME=mesa
	EGL_VENDOR=${EGL_VENDOR_FILE:-/usr/share/glvnd/egl_vendor.d/50_mesa.json}
	[ -f "$EGL_VENDOR" ] || { echo "$(basename "$0" .sh): $EGL_VENDOR is missing (package mesa): without it another EGL vendor (NVIDIA) could load a real GPU" >&2; exit 2; }
	export __EGL_VENDOR_LIBRARY_FILENAMES="$EGL_VENDOR"
	BACKEND_OPTIONS=(-Dgale.window=sdl "-Dgale.gl.samples=${SCENE_GL_SAMPLES:-1}")
	# The pointer of the X server starts at the middle of the screen, over the window: SDL reports it (enter, then a motion) where AWT's
	# canvas reported nothing. It is parked in the corner of the screen (1280x720), outside the window.
	xdotool mousemove 1279 719 || { echo "scene-check: the pointer could not be parked outside the window" >&2; exit 2; }
else
	# lavapipe only, no X server: the window is the device's own image (as gale's tools/render-api-check.sh --backend vulkan)
	BACKEND_OPTIONS=()
	unset DISPLAY WAYLAND_DISPLAY VK_ICD_FILENAMES VK_ADD_DRIVER_FILES VK_INSTANCE_LAYERS VK_LOADER_LAYERS_ENABLE GALE_VK_ALLOW_GPU
	export VK_DRIVER_FILES="$LAVAPIPE"
	export VK_LOADER_LAYERS_DISABLE='~implicit~'
	export VK_KHRONOS_VALIDATION_VALIDATE_SYNC=true
	export LP_NUM_THREADS=${LP_NUM_THREADS:-4}
fi

# draw SCENE FILE [LOG [JAVA OPTION...]]: draws the scene into FILE (OpenGL pinned, Vulkan is the default of gale since R6bis; the Vulkan
# runs name theirs after it in the options, the last -D wins); 0 when it did. When it did not, REASON says why (the first
# thing that went wrong: a run that ends with a status because the validation layer spoke is not a run that was not drawn).
REASON=
draw() {
	local scene=$1 file=$2 log=${3:-"$OUT/$1.log"}
	shift 3 2> /dev/null || shift $#
	rm -f "$file"
	# an empty user folder of its own for the scene (ewol reads its configuration there), the language of ewol and of the JVM fixed
	local home="$OUT/home/$scene"
	rm -rf "$home"
	mkdir -p "$home"
	setsid timeout -k 5 "$TIMEOUT" "$JAVA" -Xmx1g --enable-native-access=ALL-UNNAMED -Djava.awt.headless=true -Dscenecheck.shaders="$SHADERS" \
		-Duser.home="$home" -Dewol.lang=en -Duser.language=en -Duser.country=US -Duser.timezone=UTC -Dfile.encoding=UTF-8 \
		-Dsun.jnu.encoding=UTF-8 -Dsun.java2d.uiScale=1 -Dgale.backend=gl "${BACKEND_OPTIONS[@]}" "$@" \
		-cp "target/test-classes:target/classes:$(cat target/cp-test.txt)" \
		org.atriasoft.ege.scenecheck.SceneCheckRun "$scene" "$file" > "$log" 2>&1 &
	RUN_PID=$!
	wait "$RUN_PID"
	local status=$?
	kill -- "-$RUN_PID" 2> /dev/null
	RUN_PID=
	if grep -q "^FAIL [0-9]* validation message" "$log"; then
		REASON="$(grep -m1 "^FAIL [0-9]* validation message" "$log" | cut -c1-300) (see $log)"
		echo "  $REASON" >&2
		return 1
	fi
	if [ "$status" -ne 0 ]; then
		REASON="the scene ended with the status $status (see $log)"
		echo "  $REASON" >&2
		return 1
	fi
	if [ ! -s "$file" ]; then
		REASON="no picture was written (see $log)"
		echo "  $REASON" >&2
		return 1
	fi
	# the pictures are the ones of llvmpipe (OpenGL) and lavapipe (Vulkan, whose device is named llvmpipe too): a graphics
	# card (or another driver) draws other pixels
	local line=GL_RENDERER
	[ "$BACKEND" = gl ] || line=VK_DEVICE
	if ! grep -q "^scene-check-run: $line=.*llvmpipe" "$log"; then
		REASON="the scene was not drawn by llvmpipe: $(grep -m1 "^scene-check-run: $line=" "$log" || echo "no $line line") (see $log)"
		echo "  $REASON" >&2
		return 1
	fi
	if grep -q "Exception\|Error:\|ERROR" "$log"; then
		REASON="errors in $log: $(grep -m1 "Exception\|Error:\|ERROR" "$log" | cut -c1-200)"
		echo "  errors in $log:" >&2
		grep -n "Exception\|Error:\|ERROR" "$log" | head -3 >&2
		return 1
	fi
	return 0
}

# vulkan_scene SCENE: the scene on lavapipe, 1 then 4 samples, debug and not; 0 when every check passed.
vulkan_scene() {
	local scene=$1 samples debug dir log status=0 pixels levels least regions rest
	for samples in 1 4; do
		for debug in true false; do
			dir="$OUT/vulkan-s$samples-$debug"
			mkdir -p "$dir"
			log="$dir/$scene.log"
			if ! draw "$scene" "$dir/$scene.png" "$log" -Dgale.debug="$debug" -Dgale.backend=vulkan -Dgale.window=headless \
				-Dgale.vk.device=cpu -Dgale.vk.windowSamples="$samples" -Dgale.vk.pipelineCache=off; then
				echo "FAIL     $scene on Vulkan, $samples sample(s), debug $debug ($REASON)"
				status=1
				continue
			fi
			# the window has the samples asked for: a device that gave 1 where 4 were asked would draw the 1-sample picture
			if ! grep -qx "scene-check-run: SAMPLES=$samples" "$log"; then
				echo "FAIL     $scene on Vulkan, $samples sample(s): the window does not say $samples samples ($(grep -m1 '^scene-check-run: SAMPLES=' "$log" || echo "no SAMPLES line"), see $log)"
				status=1
				continue
			fi
			if [ "$debug" = true ]; then
				# the validation layer was on, and said nothing from the instance to its destruction
				if ! grep -q "validation layer on" "$log" || ! grep -q "^validation: 0 message" "$log"; then
					echo "FAIL     $scene on Vulkan, $samples sample(s): validation messages, or no validation layer (see $log)"
					status=1
					continue
				fi
			fi
			if [ "$samples" = 1 ]; then
				regions=VULKAN_REGIONS_$scene
				rest=VULKAN_REST_$scene
				within_regions "$scene on Vulkan, 1 sample, debug $debug, against OpenGL" "$REF_DIR/$scene.png" "$dir/$scene.png" "${!regions}" "${!rest}" || status=1
			else
				read -r pixels levels least <<< "$(tolerance "$scene" "${VULKAN_4_SAMPLES[@]}")"
				within "$scene on Vulkan, 4 samples, debug $debug, against 1 sample" "$OUT/vulkan-s1-$debug/$scene.png" "$dir/$scene.png" "$pixels" "$levels" "$least" || status=1
			fi
		done
		# the validation layer changes no pixel
		within "$scene on Vulkan, $samples sample(s), debug and not" "$OUT/vulkan-s$samples-true/$scene.png" "$OUT/vulkan-s$samples-false/$scene.png" 0 0 || status=1
	done
	return $status
}

# crop_check OFF REFERENCE: the view of widgetoff (480x360, at 160 pixels from the left and 40 from the bottom of a window of 640x400,
# so at (160, 0) from the top left of the picture) is the view of widget (the same widget at the corner of a window of 640x360), cropped.
# A view put at the wrong place differs almost everywhere (about 150000 pixels). The two are not equal to the pixel: CROP_MAX_PIXELS
# pixels of 172800 differ at most (137 measured, the bound 150), at most CROP_MAX_2 of them by 2 levels or more (the others by 1 level:
# a view that moved, or a lost object, shows far above that), scattered over the ground texture and none on the cubes nor the label,
# most likely the texel llvmpipe picks on a few cracks of the ground when its tiles are cut at other places (not established: no pixel
# of the view moves).
CROP_MAX_PIXELS=${CROP_MAX_PIXELS:-150}
CROP_MAX_2=${CROP_MAX_2:-5}
crop_check() {
	local off=$1 widget=$2 tmp result count count2 levels
	tmp=$(mktemp -d)
	magick "$off" -crop 480x360+160+0 +repage "$tmp/off.png" && magick "$widget" -crop 480x360+0+0 +repage "$tmp/widget.png" \
		|| { echo "FAIL     widgetoff (the view cannot be cropped)"; rm -rf "$tmp"; return 1; }
	result=$(FUZZ=0 differ "$tmp/widget.png" "$tmp/off.png" "$OUT/diff-widgetoff-crop.png") || { echo "FAIL     widgetoff crop ($result)"; rm -rf "$tmp"; return 1; }
	read -r count levels <<< "$result"
	diffmap "$tmp/widget.png" "$tmp/off.png" "$tmp/map.miff" > /dev/null || { echo "FAIL     widgetoff crop (no map of the differences)"; rm -rf "$tmp"; return 1; }
	magick -size 480x360 xc:white -colorspace Gray -depth 8 "$tmp/all.png"
	count2=$(pixels_at_least "$tmp/map.miff" "$tmp/all.png" 2)
	rm -rf "$tmp"
	if [ "$count" -le "$CROP_MAX_PIXELS" ] && [ "$count2" -le "$CROP_MAX_2" ]; then
		echo "PASS     widgetoff view against widget ($count pixels differ, at most $CROP_MAX_PIXELS; $count2 by 2 levels or more, at most $CROP_MAX_2; largest difference $levels levels)"
		rm -f "$OUT/diff-widgetoff-crop.png"
	else
		echo "FAIL     widgetoff view against widget ($count pixels differ, at most $CROP_MAX_PIXELS; $count2 by 2 levels or more, at most $CROP_MAX_2; largest difference $levels levels): $OUT/diff-widgetoff-crop.png"
		return 1
	fi
}

failed=0
for scene in "${SCENES[@]}"; do
	if [ "$BACKEND" = vulkan ]; then
		if [ ! -s "$REF_DIR/$scene.png" ]; then
			echo "FAIL     $scene (no reference: tools/scene-check.sh record $scene, on OpenGL)"
			failed=1
			continue
		fi
		vulkan_scene "$scene" || failed=1
		continue
	fi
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
		if [ "$scene" = widgetoff ]; then
			crop_check "$current" "$REF_DIR/widget.png" || failed=1
		fi
	else
		echo "FAIL     $scene ($count pixels differ, at most $MAX_PIXELS, fuzz ${FUZZ}%; largest difference $levels levels): $diff"
		failed=1
	fi
done
exit $failed
