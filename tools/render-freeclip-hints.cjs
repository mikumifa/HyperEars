// Original FreeClip 2 illustrations. Run from the project root with @resvg/resvg-js and FFmpeg.
const { Resvg } = require("@resvg/resvg-js")
const { writeFileSync } = require("node:fs")
const { execFileSync } = require("node:child_process")
const res = "system-module/src/main/res"
const name = "headset_huawei_freeclip_2"
const defs = `
<defs>
  <radialGradient id="pearl" cx=".31" cy=".23" r=".81">
    <stop stop-color="#fff"/><stop offset=".18" stop-color="#daeafe"/>
    <stop offset=".39" stop-color="#b0cced"/><stop offset=".57" stop-color="#98b8df"/>
    <stop offset=".79" stop-color="#5980af"/><stop offset=".92" stop-color="#314f77"/>
    <stop offset="1" stop-color="#95afd6"/>
  </radialGradient>
  <linearGradient id="bridge" x1=".1" x2=".75" y2=".95">
    <stop stop-color="#5d7da8"/><stop offset=".33" stop-color="#d0e4fe"/>
    <stop offset=".63" stop-color="#92b3da"/><stop offset="1" stop-color="#3c5576"/>
  </linearGradient>
  <linearGradient id="rim" x2=".1" y2="1">
    <stop stop-color="#e5f2ff"/><stop offset=".12" stop-color="#a5bfde"/>
    <stop offset=".84" stop-color="#7492ba"/><stop offset="1" stop-color="#345376"/>
  </linearGradient>
  <pattern id="weave" width="9" height="9" patternUnits="userSpaceOnUse" patternTransform="rotate(36)">
    <path d="M0 0V9 M4 0V9" stroke="white" stroke-opacity=".22" stroke-width="2"/>
    <path d="M0 2H9 M0 6H9" stroke="#284970" stroke-opacity=".25"/>
  </pattern>
  <path id="arc" d="M235 231C32 174 2 507 218 463"/>
  <path id="box" d="M77 360C77 140 116 95 360 95S643 140 643 360 604 625 360 625 77 580 77 360Z"/>
  <g id="clip">
    <g fill="none" stroke-linecap="round">
      <use href="#arc" stroke="#405e82" stroke-width="54"/>
      <use href="#arc" stroke="url(#bridge)" stroke-width="50"/>
      <use href="#arc" transform="translate(-11 -8)" stroke="#ecf7ff" stroke-width="7" opacity=".56"/>
    </g>
    <g transform="rotate(26 233 237)">
      <rect x="126" y="162" width="211" height="150" rx="75" fill="url(#pearl)" stroke="#6788b1" stroke-width="2"/>
      <path d="M151 218Q179 156 270 180" fill="none" stroke="#fff" stroke-width="6" opacity=".62"/>
      <rect x="249" y="207" width="35" height="8" rx="4" fill="#324766"/>
      <circle cx="179" cy="251" r="5" fill="#4c6688"/>
    </g>
    <circle cx="234" cy="461" r="88" fill="url(#pearl)" stroke="#53749c" stroke-width="2"/>
    <path d="M162 464Q178 519 229 524" fill="none" stroke="#d0e9ff" stroke-width="4" opacity=".53"/>
    <ellipse cx="200" cy="403" rx="21" ry="7" transform="rotate(-33 200 403)" fill="white" opacity=".84"/>
    <g transform="rotate(29 277 442)">
      <ellipse cx="277" cy="442" rx="19" ry="37" fill="#e0eeff"/>
      <ellipse cx="278" cy="442" rx="17" ry="35" fill="#58769a"/>
      <ellipse cx="279" cy="442" rx="14" ry="32" fill="#1b2f46"/>
      <path d="M275 417V467M280 416V468M285 422V462" stroke="#7799bc" stroke-dasharray="2 2"/>
    </g>
    <circle cx="217" cy="470" r="5" fill="#3f5570"/>
  </g>
</defs>`
// Opposing C bridges, leaving clearance around the outer circle in small round tiles.
const left = '<use href="#clip" transform="translate(-16 0) rotate(-7 200 360)"/>'
const right = '<use href="#clip" transform="translate(736 0) scale(-1 1) rotate(-7 200 360)"/>'
const box = `<use href="#box" fill="url(#rim)" stroke="#456185" stroke-width="3"/>
<use href="#box" fill="url(#weave)"/>
<path d="M81 281Q360 314 639 281" stroke="#d1e4f9" stroke-width="13" fill="none"/>
<path d="M81 277Q360 310 639 277" stroke="#253f60" stroke-width="8" fill="none"/>
<path d="M161 133Q360 94 559 133" fill="none" stroke="white" stroke-width="7" opacity=".55"/>
<circle cx="360" cy="343" r="10" fill="#40617a"/><circle cx="360" cy="343" r="7" fill="#b4ffdc"/>`
function render(content) {
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="720" height="720">${defs}${content}</svg>`
  return new Resvg(svg).render().asPng()
}
writeFileSync(`${res}/drawable-nodpi/${name}.png`, render(left + right))
writeFileSync(`${res}/drawable-nodpi/${name}_case.png`, render(box))
for (const [suffix, content] of [["", left + right], ["_left", left], ["_right", right]]) {
  const icon = suffix ? `<g transform="translate(${suffix === "_left" ? 134 : -402} -130) scale(1.38)">${content}</g>` : content
  const motion = "format=rgba,rotate='-0.17*pow(1-t,3)':c=none," +
    "scale=w='trunc(390-148*exp(-5*t)*cos(6*t))':h=-1:eval=frame[clip]"
  execFileSync(process.env.FFMPEG || "ffmpeg", [
    "-loglevel", "error", "-y", "-f", "image2pipe", "-vcodec", "png", "-i", "pipe:0",
    "-filter_complex", "[0:v]loop=loop=-1:size=1:start=0,setpts=N/60/TB,fps=60," + motion +
      ";color=black:s=396x396:r=60[bg];[bg][clip]overlay=(W-w)/2:(H-h)/2,scale=132:132:flags=lanczos,format=yuv420p",
    "-frames:v", "61", "-an", "-c:v", "libx264", "-profile:v", "main", "-crf", "14",
    "-movflags", "+faststart", `${res}/raw/${name}${suffix}_connect.mp4`,
  ], { input: render(icon) })
}
