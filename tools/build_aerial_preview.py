import pathlib

ROOT = pathlib.Path(__file__).resolve().parents[1]
trace_json = (ROOT / "build" / "aerial_formation_traces.json").read_text(encoding="utf-8")

html = """<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>SBW AutoLand · 空中编队与外围集结 2D 仿真预览台</title>
<style>
  :root {
    --bg: #0b111b;
    --panel: #111a28;
    --border: #22324a;
    --text: #e6eef8;
    --muted: #8ea4c0;
    --accent: #38bdf8;
    --gold: #fbbf24;
    --green: #34d399;
    --red: #f87171;
    --purple: #c084fc;
  }
  * { box-sizing: border-box; margin: 0; padding: 0; }
  body {
    background: var(--bg);
    color: var(--text);
    font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', 'Microsoft YaHei', sans-serif;
    height: 100vh;
    display: flex;
    flex-direction: column;
    overflow: hidden;
  }
  header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 10px 18px;
    background: var(--panel);
    border-bottom: 1px solid var(--border);
    gap: 12px;
    flex-wrap: wrap;
  }
  .brand {
    font-size: 15px;
    font-weight: 700;
    letter-spacing: 0.3px;
    display: flex;
    align-items: center;
    gap: 8px;
  }
  .badge {
    font-size: 11px;
    padding: 2px 8px;
    border-radius: 999px;
    background: rgba(56, 189, 248, 0.14);
    color: var(--accent);
    border: 1px solid rgba(56, 189, 248, 0.35);
    font-weight: 600;
  }
  .tabs { display: flex; gap: 6px; flex-wrap: wrap; }
  .tab {
    background: transparent;
    color: var(--muted);
    border: 1px solid var(--border);
    padding: 6px 12px;
    border-radius: 8px;
    cursor: pointer;
    font-size: 12.5px;
    transition: all 0.15s;
  }
  .tab:hover { color: var(--text); border-color: var(--accent); }
  .tab.active {
    background: rgba(56, 189, 248, 0.18);
    color: #fff;
    border-color: var(--accent);
    font-weight: 600;
  }
  main { flex: 1; display: flex; min-height: 0; }
  .canvas-wrap { flex: 1; position: relative; overflow: hidden; }
  canvas { width: 100%; height: 100%; display: block; cursor: grab; }
  canvas:active { cursor: grabbing; }
  .hud-top {
    position: absolute;
    top: 12px;
    left: 12px;
    background: rgba(11, 17, 27, 0.84);
    backdrop-filter: blur(8px);
    border: 1px solid var(--border);
    border-radius: 10px;
    padding: 10px 14px;
    max-width: 500px;
    pointer-events: none;
  }
  .hud-title { font-size: 13.5px; font-weight: 700; margin-bottom: 4px; }
  .hud-sub { font-size: 11.5px; color: var(--muted); line-height: 1.45; }
  aside {
    width: 315px;
    background: var(--panel);
    border-left: 1px solid var(--border);
    padding: 14px;
    display: flex;
    flex-direction: column;
    gap: 12px;
    overflow-y: auto;
  }
  .card {
    background: rgba(11, 17, 27, 0.55);
    border: 1px solid var(--border);
    border-radius: 10px;
    padding: 11px 12px;
  }
  .card h3 {
    font-size: 11.5px;
    text-transform: uppercase;
    letter-spacing: 0.6px;
    color: var(--muted);
    margin-bottom: 8px;
  }
  .stage-pill {
    display: inline-block;
    padding: 4px 10px;
    border-radius: 6px;
    font-size: 12px;
    font-weight: 700;
  }
  .stage-RENDEZVOUS { background: rgba(56, 189, 248, 0.2); color: var(--accent); border: 1px solid var(--accent); }
  .stage-INGRESS { background: rgba(52, 211, 153, 0.2); color: var(--green); border: 1px solid var(--green); }
  .stage-RELEASED { background: rgba(251, 191, 36, 0.2); color: var(--gold); border: 1px solid var(--gold); }
  .stage-REJOIN { background: rgba(192, 132, 252, 0.2); color: var(--purple); border: 1px solid var(--purple); }
  .stage-RTB_READY { background: rgba(52, 211, 153, 0.25); color: var(--green); border: 1px solid var(--green); }
  .metrics { display: grid; grid-template-columns: 1fr 1fr; gap: 8px; }
  .metric { background: rgba(255,255,255,0.03); border-radius: 7px; padding: 7px 9px; }
  .metric .k { font-size: 11px; color: var(--muted); }
  .metric .v { font-size: 13.5px; font-weight: 700; margin-top: 2px; }
  .roster-item {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 6px 8px;
    border-radius: 7px;
    background: rgba(255,255,255,0.025);
    margin-bottom: 6px;
    font-size: 12px;
  }
  .dot { width: 9px; height: 9px; border-radius: 50%; display: inline-block; margin-right: 6px; }
  .controls {
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 10px 16px;
    background: var(--panel);
    border-top: 1px solid var(--border);
  }
  button.ctrl {
    background: #1c2a40;
    color: var(--text);
    border: 1px solid var(--border);
    padding: 6px 12px;
    border-radius: 7px;
    cursor: pointer;
    font-size: 12.5px;
    font-weight: 600;
  }
  button.ctrl:hover { border-color: var(--accent); }
  button.ctrl.on { background: rgba(56, 189, 248, 0.22); border-color: var(--accent); color: #fff; }
  input[type=range] { flex: 1; accent-color: var(--accent); }
  .tick-label { font-family: monospace; font-size: 12.5px; color: var(--muted); min-width: 115px; text-align: right; }
</style>
</head>
<body>
<header>
  <div class="brand">
    <span>✈ SBW AutoLand · 空中编队与外围集结仿真台</span>
    <span class="badge">Java AerialFormationEngine 实跑轨迹</span>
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
      <h3>当前阶段与队形</h3>
      <div style="display:flex;align-items:center;justify-content:space-between;gap:8px;">
        <span id="stagePill" class="stage-pill"></span>
        <span id="shapeName" style="font-size:12.5px;color:var(--muted);font-weight:600;"></span>
      </div>
    </div>
    <div class="card">
      <h3>编队成员遥测</h3>
      <div id="roster"></div>
    </div>
    <div class="card">
      <h3>离线验证指标（整场）</h3>
      <div class="metrics" id="metrics"></div>
    </div>
    <div class="card" style="font-size:11.5px;color:var(--muted);line-height:1.55;">
      <h3>图例与操作</h3>
      <div>• 滚轮缩放，左键拖拽平移视角</div>
      <div>• <span style="color:var(--gold);">★ 金色</span>：当前长机（含动态接替）</div>
      <div>• <span style="color:var(--accent);">蓝色虚线圆</span>：外围 Orbit Vector Field 集合圈（避开跑道起降区）</div>
      <div>• <span style="color:var(--red);">红色虚线圆</span>：目标外围解除编队圈</div>
    </div>
  </aside>
</main>
<div class="controls">
  <button class="ctrl on" id="btnPlay">⏸ 暂停</button>
  <button class="ctrl" id="btnSpeed">1×</button>
  <button class="ctrl" id="btnFollow">🎯 跟随编队</button>
  <button class="ctrl on" id="btnTrail">轨迹</button>
  <button class="ctrl" id="btnResetView">重置视角</button>
  <input type="range" id="scrubber" min="0" max="100" value="0">
  <div class="tick-label" id="tickLabel">t=0 (0.0s)</div>
</div>
<script>
const DATA = __TRACE_JSON__;
const COLORS = ['#fbbf24', '#38bdf8', '#34d399', '#c084fc', '#fb7185'];
const STAGE_ZH = {
  RENDEZVOUS: '空中集结 (RENDEZVOUS)',
  INGRESS: '编队航渡 (INGRESS)',
  RELEASED: '解除编队 · 展开战术',
  REJOIN: '投后高空重组 (REJOIN)',
  RTB_READY: '重组完毕 · 全队返航'
};
const SHAPE_ZH = {
  PAIR: '双机伴飞',
  VEE_THREE: '三机 V 型',
  FINGER_FOUR: '四机手指阵',
  BOMBER_ECHELON: '重轰阶梯阵',
  TRANSPORT_ESCORT: 'C-130 护航阵',
  MULTI_TRANSPORT_ESCORT: '重装集群双层护航',
  STRIKE_PACKAGE_ESCORT: '打击包前导护航',
  GUNSHIP_DRONE_ESCORT: '炮艇+无人机混编',
  NUCLEAR_STRIKE_ESCORT: '狂飙核突防 SEAD 护航'
};
const TACTIC_ZH = {
  SEAD_DECOY_DIVE: '下高佯攻+热诱',
  BLAST_EVADE: '避爆心急转拉起',
  REJOIN_CLIMB: '高空安全区重组'
};

const cv = document.getElementById('cv');
const ctx = cv.getContext('2d');
let scIdx = 0, frameIdx = 0, playing = true, speed = 1, follow = false, showTrail = true;
let camX = 800, camZ = 300, zoom = 0.42;
let dragging = false, lastMX = 0, lastMY = 0;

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
  const minX = Math.min(s.airport.x - 200, s.rz.cx - s.rz.r - 120, s.target.x - 600);
  const maxX = Math.max(s.airport.x + 250, s.rz.cx + s.rz.r + 120, s.target.x + 600);
  const minZ = Math.min(s.airport.z - 200, s.rz.cz - s.rz.r - 120, s.target.z - 600);
  const maxZ = Math.max(s.airport.z + 200, s.rz.cz + s.rz.r + 120, s.target.z + 600);
  camX = (minX + maxX) / 2;
  camZ = (minZ + maxZ) / 2;
  const spanX = Math.max(400, maxX - minX);
  const spanZ = Math.max(400, maxZ - minZ);
  zoom = Math.min((cv.clientWidth - 80) / spanX, (cv.clientHeight - 80) / spanZ);
}

function selectScenario(idx) {
  scIdx = idx;
  frameIdx = 0;
  const s = current();
  document.getElementById('hudTitle').textContent = s.title;
  document.getElementById('hudSub').textContent = s.subtitle;
  document.getElementById('scrubber').max = s.frames.length - 1;
  document.getElementById('scrubber').value = 0;
  document.getElementById('metrics').innerHTML =
    '<div class="metric"><div class="k">切线出击时刻</div><div class="v">t=' + s.metrics.ingressTick + ' (' + (s.metrics.ingressTick / 20).toFixed(1) + 's)</div></div>' +
    '<div class="metric"><div class="k">目标外围解除</div><div class="v">t=' + s.metrics.releaseTick + ' (' + (s.metrics.releaseTick / 20).toFixed(1) + 's)</div></div>' +
    '<div class="metric"><div class="k">全过程最小 3D 间距</div><div class="v" style="color:var(--green)">' + s.metrics.min3dSep.toFixed(1) + ' m</div></div>' +
    '<div class="metric"><div class="k">稳态槽位最大误差</div><div class="v" style="color:var(--accent)">' + s.metrics.steadySlotErr.toFixed(1) + ' m</div></div>';
  Array.from(document.querySelectorAll('.tab')).forEach((b, i) => b.classList.toggle('active', i === idx));
  resetCamera();
}

function w2s(x, z) {
  return [cv.clientWidth / 2 + (x - camX) * zoom, cv.clientHeight / 2 + (z - camZ) * zoom];
}

function draw() {
  const s = current();
  const f = s.frames[Math.min(frameIdx, s.frames.length - 1)];
  if (follow) {
    const lead = f.planes.find(p => p.alive && p.air && p.lead) || f.planes.find(p => p.alive && p.air);
    if (lead) {
      camX += (lead.x - camX) * 0.14;
      camZ += (lead.z - camZ) * 0.14;
    }
  }

  ctx.clearRect(0, 0, cv.clientWidth, cv.clientHeight);

  // Grid
  ctx.strokeStyle = 'rgba(148, 163, 184, 0.08)';
  ctx.lineWidth = 1;
  const step = zoom > 0.7 ? 100 : 250;
  const left = camX - (cv.clientWidth / 2) / zoom;
  const right = camX + (cv.clientWidth / 2) / zoom;
  const top = camZ - (cv.clientHeight / 2) / zoom;
  const bottom = camZ + (cv.clientHeight / 2) / zoom;
  for (let gx = Math.floor(left / step) * step; gx <= right; gx += step) {
    const [sx] = w2s(gx, 0);
    ctx.beginPath(); ctx.moveTo(sx, 0); ctx.lineTo(sx, cv.clientHeight); ctx.stroke();
  }
  for (let gz = Math.floor(top / step) * step; gz <= bottom; gz += step) {
    const [, sz] = w2s(0, gz);
    ctx.beginPath(); ctx.moveTo(0, sz); ctx.lineTo(cv.clientWidth, sz); ctx.stroke();
  }

  // Airport runways (RW-N & RW-S)
  for (const rwZ of [-35, 35]) {
    const [x1, y1] = w2s(s.airport.x - 140, s.airport.z + rwZ);
    const [x2, y2] = w2s(s.airport.x + 140, s.airport.z + rwZ);
    ctx.strokeStyle = '#64748b';
    ctx.lineWidth = Math.max(4, 14 * zoom);
    ctx.beginPath(); ctx.moveTo(x1, y1); ctx.lineTo(x2, y2); ctx.stroke();
    ctx.strokeStyle = '#cbd5e1';
    ctx.lineWidth = 1;
    ctx.setLineDash([6, 6]);
    ctx.beginPath(); ctx.moveTo(x1, y1); ctx.lineTo(x2, y2); ctx.stroke();
    ctx.setLineDash([]);
  }
  const [apX, apY] = w2s(s.airport.x, s.airport.z - 60);
  ctx.fillStyle = '#94a3b8';
  ctx.font = 'bold 11px sans-serif';
  ctx.fillText('东岸双跑道机场 (RW-N / RW-S)', apX - 75, apY);

  // Offset Rendezvous Circle
  const [rcx, rcy] = w2s(s.rz.cx, s.rz.cz);
  ctx.strokeStyle = 'rgba(56, 189, 248, 0.72)';
  ctx.lineWidth = 1.8;
  ctx.setLineDash([7, 5]);
  ctx.beginPath(); ctx.arc(rcx, rcy, s.rz.r * zoom, 0, Math.PI * 2); ctx.stroke();
  ctx.setLineDash([]);
  ctx.fillStyle = 'rgba(56, 189, 248, 0.08)';
  ctx.beginPath(); ctx.arc(rcx, rcy, s.rz.r * zoom, 0, Math.PI * 2); ctx.fill();
  ctx.fillStyle = '#38bdf8';
  ctx.font = 'bold 11px sans-serif';
  ctx.fillText('外围集合圈 R=' + s.rz.r + 'm (' + (s.rz.dir > 0 ? '顺时针' : '逆时针') + ')', rcx - 68, rcy - s.rz.r * zoom - 8);

  // Target & Release Ring (follows dynamic retarget f.tx / f.tz)
  const curTx = (typeof f.tx === 'number') ? f.tx : s.target.x;
  const curTz = (typeof f.tz === 'number') ? f.tz : s.target.z;
  const [tx, ty] = w2s(curTx, curTz);
  ctx.strokeStyle = 'rgba(248, 113, 113, 0.55)';
  ctx.lineWidth = 1.5;
  ctx.setLineDash([8, 6]);
  ctx.beginPath(); ctx.arc(tx, ty, 540 * zoom, 0, Math.PI * 2); ctx.stroke();
  ctx.setLineDash([]);
  if (f.shape === 'NUCLEAR_STRIKE_ESCORT') {
    ctx.fillStyle = 'rgba(248, 113, 113, 0.14)';
    ctx.beginPath(); ctx.arc(tx, ty, 220 * zoom, 0, Math.PI * 2); ctx.fill();
    ctx.strokeStyle = 'rgba(251, 146, 60, 0.85)';
    ctx.lineWidth = 1.6;
    ctx.setLineDash([4, 4]);
    ctx.beginPath(); ctx.arc(tx, ty, 220 * zoom, 0, Math.PI * 2); ctx.stroke();
    ctx.setLineDash([]);
  }
  ctx.fillStyle = '#f87171';
  ctx.beginPath(); ctx.arc(tx, ty, 6, 0, Math.PI * 2); ctx.fill();
  ctx.font = 'bold 12px sans-serif';
  ctx.fillText((curTx !== s.target.x || curTz !== s.target.z) ? '新目标 (已改标)' : (f.shape === 'NUCLEAR_STRIKE_ESCORT' ? '核突防爆心 (避让圈 220m)' : '任务目标'), tx + 10, ty + 4);

  // Flight trails
  if (showTrail) {
    for (let pi = 0; pi < s.roster.length; pi++) {
      ctx.strokeStyle = COLORS[pi % COLORS.length] + '66';
      ctx.lineWidth = 1.6;
      ctx.beginPath();
      let started = false;
      for (let k = Math.max(0, frameIdx - 180); k <= frameIdx; k++) {
        const p = s.frames[k].planes[pi];
        if (!p.alive || !p.air) { started = false; continue; }
        const [px, py] = w2s(p.x, p.z);
        if (!started) { ctx.moveTo(px, py); started = true; }
        else ctx.lineTo(px, py);
      }
      ctx.stroke();
    }
  }

  // Formation tether lines during INGRESS
  const leader = f.planes.find(p => p.alive && p.air && p.lead);
  if (leader && f.stage === 'INGRESS') {
    const [lx, ly] = w2s(leader.x, leader.z);
    ctx.strokeStyle = 'rgba(251, 191, 36, 0.55)';
    ctx.lineWidth = 1.2;
    ctx.setLineDash([4, 4]);
    for (const p of f.planes) {
      if (!p.alive || !p.air || p.lead) continue;
      const [px, py] = w2s(p.x, p.z);
      ctx.beginPath(); ctx.moveTo(lx, ly); ctx.lineTo(px, py); ctx.stroke();
    }
    ctx.setLineDash([]);
  }

  // Aircraft icons
  for (let pi = 0; pi < f.planes.length; pi++) {
    const p = f.planes[pi];
    if (!p.alive || !p.air) continue;
    const [px, py] = w2s(p.x, p.z);
    const rad = p.hdg * Math.PI / 180;
    const dirX = -Math.sin(rad), dirZ = Math.cos(rad);
    const angle = Math.atan2(dirZ, dirX);
    const col = p.lead ? '#fbbf24' : (p.pre ? '#f472b6' : COLORS[(pi + 1) % COLORS.length]);

    ctx.save();
    ctx.translate(px, py);
    ctx.rotate(angle);
    ctx.fillStyle = col;
    ctx.beginPath();
    ctx.moveTo(11, 0);
    ctx.lineTo(-7, -7);
    ctx.lineTo(-3, 0);
    ctx.lineTo(-7, 7);
    ctx.closePath();
    ctx.fill();
    ctx.strokeStyle = '#0b111b';
    ctx.lineWidth = 1.2;
    ctx.stroke();
    ctx.restore();

    if (p.flares) {
      ctx.fillStyle = 'rgba(253, 224, 71, 0.85)';
      ctx.beginPath();
      ctx.arc(px - Math.cos(angle) * 10, py - Math.sin(angle) * 10, 4.5, 0, Math.PI * 2);
      ctx.fill();
    }
    ctx.fillStyle = col;
    ctx.font = 'bold 11px sans-serif';
    const tac = (p.tactic && TACTIC_ZH[p.tactic]) ? (' [' + TACTIC_ZH[p.tactic] + ']') : '';
    ctx.fillText((p.lead ? '★ ' : '') + s.roster[pi].label + '  Y=' + Math.round(p.y) + tac, px + 12, py - 4);
  }

  // Sidebar HUD update
  const pill = document.getElementById('stagePill');
  pill.textContent = STAGE_ZH[f.stage] || f.stage;
  pill.className = 'stage-pill stage-' + f.stage;
  document.getElementById('shapeName').textContent = SHAPE_ZH[f.shape] || f.shape;
  document.getElementById('tickLabel').textContent = 't=' + f.t + ' (' + (f.t / 20).toFixed(1) + 's)';
  document.getElementById('scrubber').value = frameIdx;

  document.getElementById('roster').innerHTML = f.planes.map((p, i) => {
    const col = !p.alive ? '#64748b' : (p.lead ? '#fbbf24' : COLORS[(i + 1) % COLORS.length]);
    const tacTag = (p.tactic && TACTIC_ZH[p.tactic]) ? ('[' + TACTIC_ZH[p.tactic] + '] ') : (p.pre ? '[前出SEAD] ' : '');
    const st = !p.alive ? '已脱队' : !p.air ? ('地面待命 (t=' + s.roster[i].takeoffTick + ')') : (tacTag + 'Y=' + Math.round(p.y) + ' · ' + p.spd.toFixed(2) + 'b/t');
    return '<div class="roster-item">' +
      '<div><span class="dot" style="background:' + col + '"></span><strong>' + (p.lead && p.alive ? '★ ' : '') + s.roster[i].label + '</strong></div>' +
      '<div style="color:var(--muted);font-family:monospace;font-size:11.5px;">' + st + '</div>' +
      '</div>';
  }).join('');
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

const tabsEl = document.getElementById('tabs');
DATA.scenarios.forEach((s, i) => {
  const b = document.createElement('button');
  b.className = 'tab';
  b.textContent = s.title;
  b.onclick = () => selectScenario(i);
  tabsEl.appendChild(b);
});

document.getElementById('btnPlay').onclick = e => {
  playing = !playing;
  e.target.textContent = playing ? '⏸ 暂停' : '▶ 播放';
  e.target.classList.toggle('on', playing);
};
const speeds = [0.5, 1, 2, 4];
let spIdx = 1;
document.getElementById('btnSpeed').onclick = e => {
  spIdx = (spIdx + 1) % speeds.length;
  speed = speeds[spIdx];
  e.target.textContent = speed + '×';
};
document.getElementById('btnFollow').onclick = e => {
  follow = !follow;
  e.target.classList.toggle('on', follow);
};
document.getElementById('btnTrail').onclick = e => {
  showTrail = !showTrail;
  e.target.classList.toggle('on', showTrail);
};
document.getElementById('btnResetView').onclick = () => {
  follow = false;
  document.getElementById('btnFollow').classList.remove('on');
  resetCamera();
};
document.getElementById('scrubber').oninput = e => {
  frameIdx = Number(e.target.value);
};
cv.addEventListener('wheel', e => {
  e.preventDefault();
  zoom *= e.deltaY < 0 ? 1.15 : 0.87;
  zoom = Math.max(0.12, Math.min(3.5, zoom));
}, { passive: false });
cv.addEventListener('mousedown', e => { dragging = true; lastMX = e.clientX; lastMY = e.clientY; });
window.addEventListener('mouseup', () => dragging = false);
window.addEventListener('mousemove', e => {
  if (!dragging) return;
  follow = false;
  document.getElementById('btnFollow').classList.remove('on');
  camX -= (e.clientX - lastMX) / zoom;
  camZ -= (e.clientY - lastMY) / zoom;
  lastMX = e.clientX; lastMY = e.clientY;
});

resize();
selectScenario(0);
loop();
</script>
</body>
</html>
""".replace("__TRACE_JSON__", trace_json)

out = ROOT / "build" / "aerial_formation_preview.html"
out.write_text(html, encoding="utf-8")
print("Wrote", out, len(html), "bytes")
