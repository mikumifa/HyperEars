#!/usr/bin/env bash
# Reproduce the pair and three native hint slots from the two bundled product renders.
set -euo pipefail
cd "$(dirname "$0")/.."
ff=${FFMPEG:-ffmpeg}
res=system-module/src/main/res
name=headset_huawei_freeclip_2
base="$res/drawable-nodpi/$name"
tmp=$(mktemp -d)
trap 'rm -r "$tmp"' EXIT
"$ff" -v error -y -i "${base}_left.png" -i "${base}_right.png" \
    -filter_complex "[0:v]format=rgba,crop=400:448:120:96[l];[1:v]format=rgba,crop=400:448:120:96[r];[l][r]hstack,pad=864:864:32:208:black@0,scale=600:600:flags=lanczos" \
    "$base.png"
for suffix in '' _left _right; do
    icon=$base.png
    if [[ -n $suffix ]]; then
        icon=$tmp/$suffix.png
        "$ff" -v error -i "$base$suffix.png" -vf 'format=rgba,crop=472:472:84:84' "$icon"
    fi
    "$ff" -v error -y -loop 1 -framerate 60 -i "$icon" \
        -filter_complex "[0:v]format=rgba,rotate='-0.17*pow(1-t,3)':c=none,scale=w='trunc(390-148*exp(-5*t)*cos(6*t))':h=-1:eval=frame[clip];color=black:s=396x396:r=60[bg];[bg][clip]overlay=(W-w)/2:(H-h)/2,scale=132:132:flags=lanczos,format=yuv420p" \
        -frames:v 61 -an -c:v libx264 -profile:v main -crf 14 -movflags +faststart \
        "$res/raw/${name}${suffix}_connect.mp4"
done
