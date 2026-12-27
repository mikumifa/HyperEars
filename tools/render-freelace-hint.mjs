// From the repository root, render the silent island clip from the original neckband PNG.
import { execFileSync } from "node:child_process";

const res = "system-module/src/main/res";
const name = "headset_huawei_freelace_pro_2";
// Keep light inside the black island and leave room for the thin neckband on both sides.
const background = "color=black:s=396x396:r=60,format=yuv444p," +
  "geq=lum='16+174*pow(max(0,1-((X-198)^2+(Y-198)^2)/39000),0.7)':cb=128:cr=128[bg]";
const motion = "[0:v]format=rgba,rotate='-0.14*pow(1-t,3)':c=none," +
  "scale=w='trunc(452-138*exp(-5*t)*cos(6*t))':h=-1:eval=frame[product]";
const composite = "[bg][product]overlay=x='(W-w)/2':y='(H-h)/2':format=yuv444," +
  "scale=132:132:flags=lanczos,format=yuv420p";
execFileSync(process.env.FFMPEG || "ffmpeg", [
  "-hide_banner", "-loglevel", "error", "-y", "-loop", "1", "-framerate", "60",
  "-i", res + "/drawable-nodpi/" + name + ".png",
  "-filter_complex", [background, motion, composite].join(";"),
  "-frames:v", "61", "-an", "-c:v", "libx264", "-profile:v", "main", "-crf", "14",
  "-movflags", "+faststart", res + "/raw/" + name + "_connect.mp4",
]);
