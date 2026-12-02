package freqassign

/** 服务根路径返回的极简演示控制台（单文件、无外部依赖）。 */
object WebPage {
  val html: String =
    """<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>频率指配校核服务 · 演示控制台（虚构数据）</title>
<style>
  :root { --bg:#0f172a; --panel:#1e293b; --panel2:#273449; --fg:#e2e8f0; --muted:#94a3b8;
          --accent:#38bdf8; --ok:#34d399; --err:#f87171; --warn:#fbbf24; --info:#60a5fa; --line:#334155; }
  * { box-sizing:border-box; }
  body { margin:0; font:14px/1.6 -apple-system,"PingFang SC","Microsoft YaHei",system-ui,sans-serif;
         background:var(--bg); color:var(--fg); }
  header { padding:20px 24px; border-bottom:1px solid var(--line); background:linear-gradient(120deg,#0b1226,#1e293b); }
  header h1 { margin:0 0 4px; font-size:20px; }
  header p { margin:0; color:var(--muted); font-size:13px; }
  main { max-width:1180px; margin:0 auto; padding:20px 16px 60px; display:grid; grid-template-columns:360px 1fr; gap:18px; }
  @media (max-width:900px){ main { grid-template-columns:1fr; } }
  .card { background:var(--panel); border:1px solid var(--line); border-radius:12px; padding:16px; }
  .card h2 { margin:0 0 12px; font-size:15px; }
  label { display:block; font-size:12px; color:var(--muted); margin:10px 0 4px; }
  input,select { width:100%; padding:8px 10px; border-radius:8px; border:1px solid var(--line);
                 background:var(--panel2); color:var(--fg); font-size:13px; }
  .row { display:grid; grid-template-columns:1fr 1fr 1fr; gap:8px; }
  .btns { display:flex; flex-wrap:wrap; gap:8px; margin-top:14px; }
  button { cursor:pointer; border:0; border-radius:8px; padding:9px 14px; font-size:13px; font-weight:600; }
  .primary { background:var(--accent); color:#082f49; }
  .secondary { background:var(--panel2); color:var(--fg); border:1px solid var(--line); }
  .example { background:transparent; color:var(--accent); border:1px dashed var(--accent); padding:6px 10px; font-weight:400; }
  button:disabled { opacity:.5; cursor:not-allowed; }
  .banner { border-radius:10px; padding:12px 14px; margin-bottom:14px; font-weight:600; }
  .banner.ok { background:rgba(52,211,153,.12); border:1px solid var(--ok); color:var(--ok); }
  .banner.bad { background:rgba(248,113,113,.12); border:1px solid var(--err); color:var(--err); }
  .band { border:1px solid var(--line); border-radius:10px; margin-bottom:14px; overflow:hidden; }
  .band-head { padding:10px 14px; background:var(--panel2); display:flex; flex-wrap:wrap; gap:6px 14px; align-items:center; }
  .band-head b { font-size:14px; }
  .pill { font-size:11px; padding:2px 8px; border-radius:999px; background:#0b1226; color:var(--muted); border:1px solid var(--line); }
  .pill.good { color:var(--ok); border-color:var(--ok); }
  table { width:100%; border-collapse:collapse; font-size:12.5px; }
  th,td { text-align:left; padding:7px 10px; border-top:1px solid var(--line); vertical-align:top; }
  th { color:var(--muted); font-weight:500; background:rgba(0,0,0,.18); }
  td.num { font-variant-numeric:tabular-nums; white-space:nowrap; }
  .tag { display:inline-block; font-size:10.5px; font-weight:700; padding:1px 7px; border-radius:6px; margin-right:6px; }
  .tag.ERROR { background:rgba(248,113,113,.18); color:var(--err); }
  .tag.WARNING { background:rgba(251,191,36,.18); color:var(--warn); }
  .tag.INFO { background:rgba(96,165,250,.18); color:var(--info); }
  .viol { padding:6px 10px; border-top:1px dashed var(--line); }
  .viol .msg { margin:2px 0 0; color:var(--fg); }
  .env { border-left:3px solid var(--warn); background:rgba(251,191,36,.07); border-radius:0 8px 8px 0; padding:8px 12px; margin-bottom:8px; font-size:12.5px; }
  .muted { color:var(--muted); }
  pre.err { white-space:pre-wrap; color:var(--err); font-size:12px; }
  .hidden { display:none; }
  footer { color:var(--muted); font-size:12px; text-align:center; padding:18px; }
  code { background:#0b1226; padding:1px 5px; border-radius:4px; }
</style>
</head>
<body>
<header>
  <h1>无线电频率指配校核服务 <span class="pill">Scala · 零第三方依赖</span></h1>
  <p>互调落点（2f₁−f₂）· 收发双工间隔 · 功率/天线高度保护距离 · 边境邻国协调频率避让。频段与台站数据均为虚构。</p>
</header>
<main>
  <section class="card">
    <h2>申请参数</h2>
    <label>申请人 / 设备</label>
    <input id="applicant" value="岚洲安保总队" placeholder="申请单位">
    <div class="row">
      <div><label>设备类型</label>
        <select id="deviceKind"><option value="walkie-talkie">对讲机</option><option value="base-station">基站</option><option value="repeater">中继站</option></select>
      </div>
      <div><label>发射功率 W</label><input id="powerW" type="number" value="25"></div>
      <div><label>天线挂高 m</label><input id="heightM" type="number" value="40"></div>
    </div>
    <div class="row">
      <div><label>天线增益 dBi</label><input id="gainDbi" type="number" step="0.1" value="2"></div>
      <div><label>信道宽度 kHz</label><input id="widthKhz" type="number" value="12.5"></div>
      <div><label>候选频率 MHz（校核用）</label><input id="txMhz" type="number" step="0.000001" placeholder="如 156.400000"></div>
    </div>
    <label>站址（虚构台站）</label>
    <select id="siteId"></select>
    <label>频段</label>
    <select id="bandId"><option value="">全部频段（搜索时遍历）</option></select>
    <label>搜索返回每频段条数</label>
    <input id="limit" type="number" value="8" min="1" max="50">
    <div class="btns">
      <button class="primary" id="btnCheck">校核指定频率</button>
      <button class="primary" id="btnAssign">搜索推荐信道</button>
    </div>
    <h2 style="margin-top:18px">一键示例</h2>
    <div class="btns">
      <button class="example" data-ex="im">① 同址互调：156.400 MHz 必被拦</button>
      <button class="example" data-ex="border">② 边境站搜索：避让北原协调频</button>
      <button class="example" data-ex="dist">③ 西郊重复 411.000：保护距离不足</button>
      <button class="example" data-ex="center">④ 市中心单工段搜索推荐</button>
    </div>
  </section>
  <section>
    <div id="result"><div class="card muted">填写参数后点击「校核」或「搜索」，或直接点左侧示例。也可用 curl 调用 <code>/api/check</code> 与 <code>/api/assign</code>。</div></div>
  </section>
</main>
<footer>freq-assign-service · 规则参数为简化工程模型的虚构标定值，不用于真实频率指配。</footer>
<script>
const $ = id => document.getElementById(id);
let NET = null;
async function loadNetwork(){
  const r = await fetch('/api/network'); NET = await r.json();
  $('siteId').innerHTML = NET.sites.map(s => `<option value="${s.id}">${s.id} · ${s.name} (${s.lat},${s.lon})</option>`).join('');
  $('bandId').innerHTML = '<option value="">全部频段（搜索时遍历）</option>' +
    NET.bands.map(b => `<option value="${b.id}">${b.id} · ${b.name}</option>`).join('');
}
function body(mode){
  const b = {
    applicant: $('applicant').value || '未命名申请人',
    deviceKind: $('deviceKind').value,
    site: { id: $('siteId').value },
    channelWidthHz: Math.round(parseFloat($('widthKhz').value || '12.5') * 1000),
    rf: { powerW: parseFloat($('powerW').value || 0), antennaHeightM: parseFloat($('heightM').value || 0),
          antennaGainDbi: parseFloat($('gainDbi').value || 0) }
  };
  const band = $('bandId').value;
  if (band) b.bandIds = [band];
  if (mode === 'check') {
    const mhz = parseFloat($('txMhz').value);
    if (!isFinite(mhz)) throw new Error('校核模式需要填写候选频率（MHz）');
    b.txHz = Math.round(mhz * 1e6);
  }
  b.limit = parseInt($('limit').value || '8', 10);
  return b;
}
function esc(s){ return String(s==null?'':s).replace(/[&<>"]/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c])); }
function sevTag(v){ return `<span class="tag ${v.severity}">${v.severity}</span>`; }
function renderCandidate(c, expanded){
  const vs = (c.violations||[]).map(v => `<div class="viol">${sevTag(v)}<code>${esc(v.rule)}</code>${v.candidateRelated===false?'<span class="pill">既有环境</span>':''}<p class="msg">${esc(v.message)}</p></div>`).join('');
  return `<tr>
    <td class="num">#${c.channelIndex}</td>
    <td class="num">${c.txMHz.toFixed(6)}</td>
    <td class="num">${c.rxMHz.toFixed(6)}</td>
    <td class="num">${c.score}</td>
    <td>${c.feasible ? '<span class="pill good">可行</span>' : `<span class="tag ERROR">阻断 ${c.blockingCount}</span>`}</td>
  </tr>${expanded && vs ? `<tr><td colspan="5" style="padding:0">${vs}</td></tr>` : ''}`;
}
function renderReport(d){
  const banner = d.feasible
    ? `<div class="banner ok">✓ 校核通过 / 存在可行指配${d.bestOverall ? '；综合最优：' + d.bestOverall.bandId + ' 发射 ' + d.bestOverall.txMHz.toFixed(6) + ' MHz（接收 ' + d.bestOverall.rxMHz.toFixed(6) + ' MHz）' : ''}</div>`
    : `<div class="banner bad">✗ 没有可行候选：所选频率/频段被规则阻断（见下方明细）</div>`;
  const env = (d.environmentFindings||[]).length
    ? `<div class="card" style="margin-bottom:14px"><h2>站址簇内既有互调隐患（环境审计，不阻断本次申请）</h2>` +
      d.environmentFindings.map(v => `<div class="env">${sevTag(v)}${esc(v.message)}</div>`).join('') + `</div>` : '';
  const bands = (d.bands||[]).map(br => {
    const best = br.best ? `<span class="pill good">推荐 #${br.best.channelIndex} · ${br.best.txMHz.toFixed(6)} MHz</span>` : '<span class="pill">无可行信道</span>';
    const rows = (br.candidates||[]).map(c => renderCandidate(c, true)).join('');
    return `<div class="band">
      <div class="band-head"><b>${esc(br.bandId)}</b><span class="muted">${esc(br.bandName)}</span>
        <span class="pill">栅格 ${br.spacingHz/1000} kHz</span><span class="pill">双工 +${br.duplexShiftHz/1e6} MHz</span>
        <span class="pill good">可行 ${br.feasibleCount}/${br.totalChannels}</span>${best}</div>
      <table><thead><tr><th>信道</th><th>发射 MHz</th><th>接收 MHz</th><th>评分</th><th>结论</th></tr></thead>
      <tbody>${rows}</tbody></table></div>`;
  }).join('');
  $('result').innerHTML = banner + env + bands;
}
async function call(mode){
  let b;
  try { b = body(mode); } catch(e){ $('result').innerHTML = `<div class="card"><pre class="err">${esc(e.message)}</pre></div>`; return; }
  $('result').innerHTML = '<div class="card muted">校核中…</div>';
  try {
    const r = await fetch('/api/' + mode, { method:'POST', headers:{'Content-Type':'application/json'}, body: JSON.stringify(b) });
    const d = await r.json();
    if (!r.ok) { $('result').innerHTML = `<div class="card"><pre class="err">HTTP ${r.status}: ${esc(d.error||'')}</pre></div>`; return; }
    renderReport(d);
  } catch(e){ $('result').innerHTML = `<div class="card"><pre class="err">请求失败: ${esc(e.message)}</pre></div>`; }
}
const EXAMPLES = {
  im: { applicant:'岚洲安保总队', deviceKind:'walkie-talkie', site:'S-LZ-01', band:'SX-156-SIMPLEX',
        power:25, height:40, gain:2, width:12.5, tx:'156.400000', mode:'check' },
  border: { applicant:'望关镇应急通信分队', deviceKind:'base-station', site:'S-WG-01', band:'',
        power:50, height:50, gain:4, width:12.5, tx:'', mode:'assign' },
  dist: { applicant:'岚洲西物流园区基站', deviceKind:'base-station', site:'S-LZ-02', band:'UHF-410-DUP',
        power:50, height:30, gain:3, width:12.5, tx:'411.000000', mode:'check' },
  center: { applicant:'岚洲安保总队', deviceKind:'walkie-talkie', site:'S-LZ-01', band:'SX-156-SIMPLEX',
        power:25, height:40, gain:2, width:12.5, tx:'', mode:'assign' }
};
function applyExample(k){
  const e = EXAMPLES[k];
  $('applicant').value = e.applicant; $('deviceKind').value = e.deviceKind;
  $('siteId').value = e.site; $('bandId').value = e.band;
  $('powerW').value = e.power; $('heightM').value = e.height; $('gainDbi').value = e.gain;
  $('widthKhz').value = e.width; $('txMhz').value = e.tx;
  call(e.mode);
}
$('btnCheck').onclick = () => call('check');
$('btnAssign').onclick = () => call('assign');
document.querySelectorAll('.example').forEach(btn => btn.onclick = () => applyExample(btn.dataset.ex));
loadNetwork().catch(e => { $('result').innerHTML = `<div class="card"><pre class="err">加载网络数据失败: ${esc(e.message)}</pre></div>`; });
</script>
</body>
</html>
"""
}
