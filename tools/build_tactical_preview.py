import pathlib

ROOT = pathlib.Path(__file__).resolve().parents[1]
trace_json = (ROOT / "build" / "tactical_attack_traces.json").read_text(encoding="utf-8")

html = """<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>SBW AutoLand · 目标区战术进攻 2D 仿真预览台</title>
<style>
  :root {
    --bg: #0b111b; --panel: #111a28; --border: #22324a;
    --text: #e6eef8; --muted: #8ea4c0;
    --accent: #38bdf8; --gold: #fbbf24; --green: #34d399; --red: #f87171; --purple: #c084fc;
  }
  * { box-sizing: border-box; margin: 0; padding: 0; }
  body {
    background: var(--bg); color: var(--text);
    font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', 'Microsoft YaHei', sans-serif;
    height: 100vh; display: flex; flex-direction: column; overflow: hidden;
  }
  header {
    display: flex; align-items: center; justify-content: space-between;
    padding: 10px 18px; background: var(--panel); border-bottom: 1px solid var(--border);
    gap: 10px; flex-wrap: wrap;
  }
  .brand { font-size: 15px; font-weight: 700; display: flex; align-items: center; gap: 8px; }
  .badge {
    font-size: 11px; padding: 2px 8px; border-radius: 999px;
    background: rgba(248, 113, 113, 0.16); color: var(--red); border: 1px solid rgba(248, 113, 113, 0.4);
  }
  .tabs { display: flex; gap: 6px; flex-wrap: wrap; }
  .tab {
    background: transparent; color: var(--muted); border: 1px solid var(--border);
    padding: 6px 11px; border-radius: 8px; cursor: pointer; font-size: 12px;
  }
  .tab:hover { color: var(--text); border-color: var(--accent); }
  .tab.active { background: rgba(56, 189, 248, 0.18); color: #fff; border-color: var(--accent); font-weight: 600; }
  main { flex: 1; display: flex; min-height: 0; }
  .canvas-wrap { flex: 1; position: relative; overflow: hidden; }
  canvas { width: 100%; height: 100%; display: block; cursor: grab; }
  canvas:active { cursor: grabbing; }
  .hud-top {
    position: absolute; top: 12px; left: 12px;
    background: rgba(11, 17, 27, 0.85); backdrop-filter: blur(8px);
    border: 1px solid var(--border); border-radius: 10px; padding: 10px 14px;
    max-width: 520px; pointer-events: none;
  }
  .hud-title { font-size: 13.5px; font-weight: 700; margin-bottom: 4px; }
  .hud-sub { font-size: 11.5px; color: var(--muted); line-height: 1.45; }
  aside {
    width: 330px; background: var(--panel); border-left: 1px solid var(--border);
    padding: 14px; display: flex; flex-direction: column; gap: 12px; overflow-y: auto;
  }
  .card { background: rgba(11, 17, 27, 0.55); border: 1px solid var(--border); border-radius: 10px; padding: 11px 12px; }
  .card h3 { font-size: 11.5px; color: var(--muted); margin-bottom: 8px; letter-spacing: 0.5px; }
  .pill { display: inline-block; padding: 3px 9px; border-radius: 6px; font-size: 11.5px; font-weight: 700; margin-right: 6px; }
  .pill-blue { background: rgba(56,189,248,0.2); color: var(--accent); border: 1px solid var(--accent); }
  .pill-green { background: rgba(52,211,153,0.2); color: var(--green); border: 1px solid var(--green); }
  .pill-gold { background: rgba(251,191,36,0.2); color: var(--gold); border: 1px solid var(--gold); }
  .row {
    display: flex; align-items: center; justify-content: space-between; gap: 8px;
    padding: 6px 8px; border-radius: 7px; background: rgba(255,255,255,0.025);
    margin-bottom: 6px; font-size: 12px;
  }
  .dot { width: 9px; height: 9px; border-radius: 50%; display: inline-block; margin-right: 6px; }
  .controls {
    display: flex; align-items: center; gap: 10px; padding: 10px 16px;
    background: var(--panel); border-top: 1px solid var(--border);
  }
  button.ctrl {
    background: #1c2a40; color: var(--text); border: 1px solid var(--border);
    padding: 6px 12px; border-radius: 7px; cursor: pointer; font-size: 12.5px; font-weight: 600;
  }
  button.ctrl.on { background: rgba(56, 189, 248, 0.22); border-color: var(--accent); color: #fff; }
  input[type=range] { flex: 1; accent-color: var(--accent); }
  .tick-label { font-family: monospace; font-size: 12.5px; color: var(--muted); min-width: 110px; text-align: right; }
</style>
</head>
<body>
<header>
  <div class="brand">
    <span>🎯 SBW AutoLand · 目标区战术进攻 2D 仿真台</span>
    <span class="badge">Java TacticalAttackEngine 实跑轨迹</span>
  </div>
  <div class="tabs" id="tabs"></div>
</header>
<main>
  <div class="canvas-wrap">
    <canvas id="cv"></canvas>
    <div class="hud-top">
      <div class="hud-title" id="hudTitle"></div>
      <div class="hud-sub" id="hudSub"></div>
    </div>
  </div>
  <aside>
    <div class="card">
      <h3>实时战区状态</h3>
      <div id="flags"></div>
    </div>
    <div class="card">
      <h3>编队机群执行状态</h3>
      <div id="roster"></div>
    </div>
    <div class="card">
      <h3>战区目标清单</h3>
      <div id="threats"></div>
    </div>
  </aside>
</main>
<div class="controls">
  <button class="ctrl on" id="btnPlay">⏸ 暂停</button>
  <button class="ctrl" id="btnSpeed">1×</button>
  <button class="ctrl on" id="btnTrail">轨迹</button>
  <button class="ctrl" id="btnReset">重置视角</button>
  <input type="range" id="scrubber" min="0" max="100" value="0">
  <div class="tick-label" id="tickLabel">t=0</div>
</div>
<script>
const DATA = __TRACE_JSON__;
const COLORS = ['#38bdf8', '#fbbf24', '#34d399', '#c084fc', '#f472b6', '#fb923c'];
const CLS_COLOR = { AIRBORNE: '#38bdf8', ANTI_AIR: '#f43f5e', ARMORED_VEHICLE: '#fb923c', LIGHT_VEHICLE: '#facc15', INFANTRY: '#a3e635' };

const cv = document.getElementById('cv');
const ctx = cv.getContext('2d');
let scIdx = 0, frameIdx = 0, playing = true, speed = 1, showTrail = true;
let camX = 0, camZ = 0, zoom = 0.85, dragging = false, lastMX = 0, lastMY = 0;

function resize() {
  const dpr = window.devicePixelRatio || 1;
  cv.width = cv.clientWidth * dpr;
  cv.height = cv.clientHeight * dpr;
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
}
window.addEventListener('resize', resize);

function current() { return DATA.scenarios[scIdx]; }

function resetCamera() {
  const s = current();
  camX = s.mode === 'BOMBING_RUN_AB' ? (s.cx + s.ex) / 2 - 120 : s.cx - 60;
  camZ = s.mode === 'BOMBING_RUN_AB' ? (s.cz + s.ez) / 2 : s.cz;
  zoom = Math.min(cv.clientWidth / 1050, cv.clientHeight / 780);
}

function selectScenario(i) {
  scIdx = i;
  frameIdx = 0;
  const s = current();
  document.getElementById('hudTitle').textContent = s.title;
  document.getElementById('hudSub').textContent = s.subtitle;
  document.getElementById('scrubber').max = s.frames.length - 1;
  document.getElementById('scrubber').value = 0;
  Array.from(document.querySelectorAll('.tab')).forEach((b, k) => b.classList.toggle('active', k === i));
  resetCamera();
}

function w2s(x, z) {
  return [cv.clientWidth / 2 + (x - camX) * zoom, cv.clientHeight / 2 + (z - camZ) * zoom];
}

function draw() {
  const s = current();
  const f = s.frames[Math.min(frameIdx, s.frames.length - 1)];
  ctx.clearRect(0, 0, cv.clientWidth, cv.clientHeight);

  // Grid
  ctx.strokeStyle = 'rgba(148,163,184,0.08)';
  ctx.lineWidth = 1;
  for (let gx = -1200; gx <= 1200; gx += 100) {
    const [sx] = w2s(gx, 0);
    ctx.beginPath(); ctx.moveTo(sx, 0); ctx.lineTo(sx, cv.clientHeight); ctx.stroke();
  }
  for (let gz = -1200; gz <= 1200; gz += 100) {
    const [, sz] = w2s(0, gz);
    ctx.beginPath(); ctx.moveTo(0, sz); ctx.lineTo(cv.clientWidth, sz); ctx.stroke();
  }

  // Tactical zone geometry
  const [cx, cy] = w2s(s.cx, s.cz);
  if (s.mode === 'BOMBING_RUN_AB') {
    const [ex, ey] = w2s(s.ex, s.ez);
    ctx.strokeStyle = 'rgba(251, 191, 36, 0.85)';
    ctx.lineWidth = 3;
    ctx.setLineDash([10, 6]);
    ctx.beginPath(); ctx.moveTo(cx, cy); ctx.lineTo(ex, ey); ctx.stroke();
    ctx.setLineDash([]);
    ctx.fillStyle = '#fbbf24';
    ctx.beginPath(); ctx.arc(cx, cy, 6, 0, Math.PI * 2); ctx.fill();
    ctx.beginPath(); ctx.arc(ex, ey, 6, 0, Math.PI * 2); ctx.fill();
    ctx.font = 'bold 12px sans-serif';
    ctx.fillText('起点 A (开始投弹)', cx - 40, cy - 12);
    ctx.fillText('终点 B (投完脱离)', ex - 30, ey - 12);
  } else {
    const col = s.mode === 'CAP_ZONE' ? (f.airSup ? '#34d399' : '#38bdf8')
              : s.mode === 'MQ9_ISR_RECON' ? '#c084fc'
              : s.mode === 'AIRDROP_ESCORT_SPLIT' ? '#34d399' : '#f87171';
    ctx.strokeStyle = col;
    ctx.fillStyle = col + '14';
    ctx.lineWidth = 2;
    ctx.setLineDash([8, 5]);
    ctx.beginPath(); ctx.arc(cx, cy, s.r * zoom, 0, Math.PI * 2); ctx.fill(); ctx.stroke();
    ctx.setLineDash([]);
    if (s.mode === 'AIRDROP_ESCORT_SPLIT') {
      ctx.strokeStyle = '#fbbf24';
      ctx.beginPath(); ctx.arc(cx, cy, 25 * zoom, 0, Math.PI * 2); ctx.stroke();
      ctx.fillStyle = '#fbbf24';
      ctx.font = 'bold 11px sans-serif';
      ctx.fillText('25m 零弹坑空投核心', cx + 18, cy + 4);
    }
  }

  // Impacts / Bomb craters / Parachute drops
  for (const im of f.impacts) {
    const [ix, iy] = w2s(im.x, im.z);
    if (im.k === 'DROP') {
      ctx.fillStyle = 'rgba(52, 211, 153, 0.9)';
      ctx.beginPath(); ctx.arc(ix, iy, 6, 0, Math.PI * 2); ctx.fill();
      ctx.fillStyle = '#a7f3d0';
      ctx.font = 'bold 10px sans-serif';
      ctx.fillText('伞车落点', ix + 8, iy + 3);
    } else if (im.k === 'BOMB') {
      ctx.fillStyle = 'rgba(251, 146, 60, 0.85)';
      ctx.beginPath(); ctx.arc(ix, iy, 4.5, 0, Math.PI * 2); ctx.fill();
    } else {
      ctx.strokeStyle = 'rgba(248, 113, 113, 0.9)';
      ctx.lineWidth = 2;
      ctx.beginPath(); ctx.arc(ix, iy, 8, 0, Math.PI * 2); ctx.stroke();
    }
  }

  // Threats
  for (let i = 0; i < f.threats.length; i++) {
    const t = f.threats[i];
    const [tx, ty] = w2s(t.x, t.z);
    if (!t.alive) {
      ctx.strokeStyle = '#475569';
      ctx.lineWidth = 1.5;
      ctx.beginPath(); ctx.moveTo(tx - 5, ty - 5); ctx.lineTo(tx + 5, ty + 5); ctx.moveTo(tx + 5, ty - 5); ctx.lineTo(tx - 5, ty + 5); ctx.stroke();
      continue;
    }
    const c = CLS_COLOR[t.cls] || '#f87171';
    ctx.fillStyle = c;
    ctx.beginPath(); ctx.arc(tx, ty, t.cls === 'AIRBORNE' ? 6 : 5, 0, Math.PI * 2); ctx.fill();
    if (t.det) {
      ctx.strokeStyle = '#c084fc';
      ctx.lineWidth = 1.6;
      ctx.beginPath(); ctx.arc(tx, ty, 11, 0, Math.PI * 2); ctx.stroke();
    }
    ctx.fillStyle = c;
    ctx.font = 'bold 11px sans-serif';
    ctx.fillText(s.threatNames[i] + (t.det ? ' [已点亮]' : ''), tx + 9, ty + 4);
  }

  // Trails
  if (showTrail) {
    for (let pi = 0; pi < s.roster.length; pi++) {
      ctx.strokeStyle = COLORS[pi % COLORS.length] + '55';
      ctx.lineWidth = 1.5;
      ctx.beginPath();
      for (let k = Math.max(0, frameIdx - 120); k <= frameIdx; k++) {
        const p = s.frames[k].planes[pi];
        const [px, py] = w2s(p.x, p.z);
        if (k === Math.max(0, frameIdx - 120)) ctx.moveTo(px, py);
        else ctx.lineTo(px, py);
      }
      ctx.stroke();
    }
  }

  // Planes
  for (let pi = 0; pi < f.planes.length; pi++) {
    const p = f.planes[pi];
    const [px, py] = w2s(p.x, p.z);
    const rad = p.hdg * Math.PI / 180;
    const ang = Math.atan2(Math.cos(rad), -Math.sin(rad));
    const col = COLORS[pi % COLORS.length];
    ctx.save();
    ctx.translate(px, py);
    ctx.rotate(ang);
    ctx.fillStyle = col;
    ctx.beginPath(); ctx.moveTo(11, 0); ctx.lineTo(-7, -7); ctx.lineTo(-3, 0); ctx.lineTo(-7, 7); ctx.closePath(); ctx.fill();
    ctx.strokeStyle = '#0b111b'; ctx.lineWidth = 1.2; ctx.stroke();
    ctx.restore();
    if (p.flares) {
      ctx.fillStyle = 'rgba(253,224,71,0.85)';
      ctx.beginPath(); ctx.arc(px - Math.cos(ang) * 10, py - Math.sin(ang) * 10, 4, 0, Math.PI * 2); ctx.fill();
    }
    ctx.fillStyle = col;
    ctx.font = 'bold 11px sans-serif';
    ctx.fillText(s.roster[pi].label + ' [' + p.st + ']', px + 11, py - 4);
  }

  // Sidebar
  const flags = [];
  if (f.airSup) flags.push('<span class="pill pill-green">✅ 空优已确立</span>');
  if (f.areaClr) flags.push('<span class="pill pill-green">✅ AREA CLEAR · 自动返航</span>');
  if (f.split) flags.push('<span class="pill pill-blue">✈ 投后已自动分流</span>');
  if (!flags.length) flags.push('<span class="pill pill-gold">⚡ 战术执行中</span>');
  document.getElementById('flags').innerHTML = flags.join('');

  document.getElementById('roster').innerHTML = f.planes.map((p, i) =>
    '<div class="row"><div><span class="dot" style="background:' + COLORS[i % COLORS.length] + '"></span><strong>' + s.roster[i].label + '</strong></div>' +
    '<div style="color:var(--muted);font-size:11px;">' + p.st + ' · 弹 ' + p.ammo + '</div></div>'
  ).join('');

  document.getElementById('threats').innerHTML = f.threats.length === 0
    ? '<div style="font-size:12px;color:var(--muted);">直线走廊地毯轰炸模式（已投弹 ' + f.impacts.length + ' 枚）</div>'
    : f.threats.map((t, i) =>
        '<div class="row"><div><span class="dot" style="background:' + (t.alive ? (CLS_COLOR[t.cls] || '#f87171') : '#475569') + '"></span>' + s.threatNames[i] + '</div>' +
        '<div style="color:' + (t.alive ? 'var(--text)' : 'var(--green)') + ';font-size:11px;">' + (t.alive ? (t.det ? '已点亮' : '存活') : '已摧毁') + '</div></div>'
      ).join('');

  document.getElementById('tickLabel').textContent = 't=' + f.t + ' (' + (f.t / 20).toFixed(1) + 's)';
  document.getElementById('scrubber').value = frameIdx;
}

let accum = 0;
function loop() {
  if (playing) {
    accum += speed * 0.5;
    while (accum >= 1) {
      accum -= 1;
      frameIdx = (frameIdx + 1) % current().frames.length;
    }
  }
  draw();
  requestAnimationFrame(loop);
}

const tabs = document.getElementById('tabs');
DATA.scenarios.forEach((s, i) => {
  const b = document.createElement('button');
  b.className = 'tab';
  b.textContent = s.title;
  b.onclick = () => selectScenario(i);
  tabs.appendChild(b);
});
document.getElementById('btnPlay').onclick = e => { playing = !playing; e.target.textContent = playing ? '⏸ 暂停' : '▶ 播放'; e.target.classList.toggle('on', playing); };
const spds = [0.5, 1, 2, 4]; let si = 1;
document.getElementById('btnSpeed').onclick = e => { si = (si + 1) % spds.length; speed = spds[si]; e.target.textContent = speed + '×'; };
document.getElementById('btnTrail').onclick = e => { showTrail = !showTrail; e.target.classList.toggle('on', showTrail); };
document.getElementById('btnReset').onclick = resetCamera;
document.getElementById('scrubber').oninput = e => { frameIdx = Number(e.target.value); };
cv.addEventListener('wheel', e => { e.preventDefault(); zoom = Math.max(0.2, Math.min(3.5, zoom * (e.deltaY < 0 ? 1.15 : 0.87))); }, { passive: false });
cv.addEventListener('mousedown', e => { dragging = true; lastMX = e.clientX; lastMY = e.clientY; });
window.addEventListener('mouseup', () => dragging = false);
window.addEventListener('mousemove', e => { if (!dragging) return; camX -= (e.clientX - lastMX) / zoom; camZ -= (e.clientY - lastMY) / zoom; lastMX = e.clientX; lastMY = e.clientY; });

resize();
selectScenario(0);
loop();
</script>
</body>
</html>
""".replace("__TRACE_JSON__", trace_json)

out = ROOT / "build" / "tactical_attack_preview.html"
out.write_text(html, encoding="utf-8")
print("Wrote", out, len(html), "bytes")
