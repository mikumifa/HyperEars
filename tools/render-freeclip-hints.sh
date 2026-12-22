#!/usr/bin/env bash
# No argument reproduces FreeClip 2. Pass pro5 for the bundled FreeBuds Pro 5 renders.
set -euo pipefail
cd "$(dirname "$0")/.."
ff=${FFMPEG:-ffmpeg}
res=system-module/src/main/res
case ${1:-freeclip2} in
    freeclip2) name=headset_huawei_freeclip_2; crop=472:472:84:84 ;;
    pro5) name=headset_huawei_freebuds_pro_5; crop=560:560:40:40 ;;
    *) echo "usage: $0 [freeclip2|pro5]" >&2; exit 2 ;;
esac
base="$res/drawable-nodpi/$name"
tmp=$(mktemp -d)
trap 'rm -r "$tmp"' EXIT
# Pro 5 ships a dedicated pair render. Only FreeClip 2 needs left/right assembly.
if [[ $name == headset_huawei_freeclip_2 ]]; then
    "$ff" -v error -y -i "${base}_left.png" -i "${base}_right.png" \
        -filter_complex "[0:v]format=rgba,crop=400:448:120:96[l];[1:v]format=rgba,crop=400:448:120:96[r];[l][r]hstack,pad=864:864:32:208:black@0,scale=600:600:flags=lanczos" \
        "$base.png"
fi
for suffix in '' _left _right; do
    icon=$base.png
    if [[ -n $suffix ]]; then
        icon=$tmp/$suffix.png
        "$ff" -v error -i "$base$suffix.png" -vf "format=rgba,crop=$crop" "$icon"
    fi
    "$ff" -v error -y -loop 1 -framerate 60 -i "$icon" \
        -filter_complex "[0:v]format=rgba,rotate='-0.17*pow(1-t,3)':c=none,scale=w='trunc(390-148*exp(-5*t)*cos(6*t))':h=-1:eval=frame[clip];color=black:s=396x396:r=60[bg];[bg][clip]overlay=(W-w)/2:(H-h)/2,scale=132:132:flags=lanczos,format=yuv420p" \
        -frames:v 61 -an -c:v libx264 -profile:v main -crf 14 -movflags +faststart \
        "$res/raw/${name}${suffix}_connect.mp4"
done
