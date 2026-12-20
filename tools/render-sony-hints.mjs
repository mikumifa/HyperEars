// Run from the project root with FFmpeg (libx264) on PATH to regenerate the two island clips.
import { execFileSync } from "node:child_process";

const res = "system-module/src/main/res";
for (const [model, offset] of [["inzone_h9_ii", 69], ["wh_1000xm6", 19]]) {
  const name = "headset_sony_" + model;
  // Keep the frame edges black. A soft light behind the dark earcups preserves their outline.
  const backdrop = "color=black:s=396x396:r=60,format=yuv444p," +
    "geq=lum='16+138*pow(max(0,1-((X-198)^2+(Y-198)^2)/38025),1.4)':cb=128:cr=128[bg]";
  const motion = "[0:v]format=rgba," +
    "rotate='-0.22*pow(1-t,3)':c=none," +
    "scale=w='trunc(540-178*exp(-5*t)*cos(6*t))':h=-1:eval=frame[product]";
  const composite = "[bg][product]overlay=x='(W-w)/2+" + offset +
    "*w/720':y='(H-h)/2':format=yuv444,scale=132:132:flags=lanczos,format=yuv420p";
  execFileSync(process.env.FFMPEG || "ffmpeg", [
    "-hide_banner", "-loglevel", "error", "-y", "-loop", "1", "-framerate", "60",
    "-i", res + "/drawable-nodpi/" + name + ".png",
    "-filter_complex", [backdrop, motion, composite].join(";"),
    "-frames:v", "61", "-an", "-c:v", "libx264", "-profile:v", "main", "-crf", "14",
    "-movflags", "+faststart", res + "/raw/" + name + "_connect.mp4",
  ]);
}
