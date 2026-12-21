#!/usr/bin/env bash
# Local-only RRO. Never copy the vendor archive or generated APK into version control.
set -euo pipefail
if [[ $# != 2 ]]; then
    echo "Usage: $0 /path/to/000167_XX.zip /path/to/local.apk" >&2
    exit 2
fi
input=$1
output=$2
ff=${FFMPEG:-ffmpeg}
tmp=$(mktemp -d)
trap 'rm -r "$tmp"' EXIT
name=headset_huawei_freeclip_2
package=dev.hyperears.freeclip2.art
res=$tmp/res
mkdir -p "$res/drawable-nodpi" "$res/raw" "$res/xml"
model=$(unzip -Z1 "$input" | sed -nE 's@^(000167_[0-9]{2})/iv_device_logo.png$@\1@p')
[[ $model =~ ^000167_[0-9]{2}$ ]] || { echo "Expected one FreeClip 2 colour pack" >&2; exit 1; }
for part in find_left_icon find_right_icon iv_device_logo; do
    unzip -p "$input" "$model/$part.png" > "$tmp/$part.png"
done
# Keep both product renders upright. Lay them out on one transparent square for round tiles.
"$ff" -v error -i "$tmp/find_left_icon.png" -i "$tmp/find_right_icon.png" \
    -filter_complex "[0:v]format=rgba,crop=400:448:120:96[l];[1:v]format=rgba,crop=400:448:120:96[r];[l][r]hstack,pad=864:864:32:208:black@0,scale=600:600:flags=lanczos" \
    "$res/drawable-nodpi/$name.png"
cp "$tmp/iv_device_logo.png" "$res/drawable-nodpi/${name}_case.png"
for suffix in '' _left _right; do
    icon=$res/drawable-nodpi/$name.png
    if [[ -n $suffix ]]; then
        icon=$tmp/$suffix.png
        "$ff" -v error -i "$tmp/find${suffix}_icon.png" -vf 'format=rgba,crop=472:472:84:84' "$icon"
    fi
    "$ff" -v error -loop 1 -framerate 60 -i "$icon" \
        -filter_complex "[0:v]format=rgba,rotate='-0.17*pow(1-t,3)':c=none,scale=w='trunc(390-148*exp(-5*t)*cos(6*t))':h=-1:eval=frame[clip];color=black:s=396x396:r=60[bg];[bg][clip]overlay=(W-w)/2:(H-h)/2,scale=132:132:flags=lanczos,format=yuv420p" \
        -frames:v 61 -an -c:v libx264 -profile:v main -crf 14 -movflags +faststart \
        "$res/raw/${name}${suffix}_connect.mp4"
done
cat > "$tmp/AndroidManifest.xml" <<XML
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$package" android:versionCode="1">
    <uses-sdk android:minSdkVersion="35" android:targetSdkVersion="36"/>
    <overlay android:targetPackage="dev.hyperears" android:targetName="FreeClip2Artwork"
        android:resourcesMap="@xml/artwork" android:isStatic="false"/>
    <application android:label="FreeClip 2 · $model" android:hasCode="false" android:allowBackup="false"/>
</manifest>
XML
{
    echo '<overlay>'
    for item in drawable/$name drawable/${name}_case raw/${name}_connect raw/${name}_left_connect raw/${name}_right_connect; do
        echo "<item target=\"$item\" value=\"@$item\"/>"
    done
    echo '</overlay>'
} > "$res/xml/artwork.xml"
aapt2 compile --dir "$res" -o "$tmp/resources.zip"
aapt2 link -I "$ANDROID_HOME/platforms/android-37.2/android.jar" --manifest "$tmp/AndroidManifest.xml" \
    --no-resource-deduping --no-resource-removal -0 mp4 -o "$tmp/pack.apk" "$tmp/resources.zip"
zipalign -f 4 "$tmp/pack.apk" "$tmp/aligned.apk"
# Only a local Android debug certificate. This package has no code, components or permissions.
apksigner sign --ks "$HOME/.android/debug.keystore" --ks-key-alias androiddebugkey \
    --ks-pass pass:android --out "$output" "$tmp/aligned.apk"
apksigner verify "$output"
