'use strict';

const ALGORITHMS = ['TOKEN_BUCKET', 'LEAKING_BUCKET', 'FIXED_WINDOW', 'SLIDING_WINDOW_LOG', 'SLIDING_WINDOW_COUNTER'];
if (!window.Chart) throw new Error('Chart.js could not be loaded from cdn.jsdelivr.net (offline, or blocked by an extension?)');
const INFO = window.ALGORITHM_INFO;
const flow = window.FlowDiagram || { onMetrics() {}, setAlgorithm() {}, setVisible() {} };
const SHORT = {
  TOKEN_BUCKET: 'Token bucket', LEAKING_BUCKET: 'Leaking bucket', FIXED_WINDOW: 'Fixed window',
  SLIDING_WINDOW_LOG: 'Sliding log', SLIDING_WINDOW_COUNTER: 'Sliding counter',
};
const HISTORY = 60; // seconds on the live charts

const root = document.querySelector('.viz-root');
const $ = (sel) => document.querySelector(sel);
const $$ = (sel) => Array.from(document.querySelectorAll(sel));
const css = (name) => getComputedStyle(root).getPropertyValue(name).trim();
const algoColor = (a) => css(`--series-${ALGORITHMS.indexOf(a) + 1}`); // fixed colour per algorithm
const fmt = new Intl.NumberFormat();
const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

const state = { config: null, active: null, tab: 'live', tourStop: null, liveWindow: [], lastRunId: null, lastRunning: false };

// ================================================================== tabs

function showTab(name) {
  state.tab = name;
  $$('.tab-btn').forEach((b) => {
    const on = b.dataset.tab === name;
    b.classList.toggle('active', on);
    b.setAttribute('aria-selected', String(on));
  });
  $$('.tab-panel').forEach((p) => { p.hidden = p.id !== `tab-${name}`; });
  charts.forEach((c) => c.resize()); // canvases in hidden tabs have no size until shown
  flow.setVisible(name === 'design');
  if (name === 'code' && window.CodeTour) window.CodeTour.show(state.tourStop);
  if (name === 'live') pollState();
}
$$('.tab-btn').forEach((b) => b.addEventListener('click', () => showTab(b.dataset.tab)));
document.addEventListener('click', (e) => {
  const link = e.target.closest('[data-goto]');
  if (link) { e.preventDefault(); showTab(link.dataset.goto); }
});

if (localStorage.getItem('rl-first-run-dismissed')) $('#first-run').remove();
$('#dismiss-first-run')?.addEventListener('click', () => {
  localStorage.setItem('rl-first-run-dismissed', '1');
  $('#first-run').remove();
});

// ================================================================== charts

Chart.defaults.font.family = 'system-ui, -apple-system, "Segoe UI", sans-serif';
Chart.defaults.font.size = 12;
Chart.defaults.animation = false;
Chart.defaults.maintainAspectRatio = false;

function themeChart(chart) {
  chart.options.color = css('--text-secondary');
  for (const scale of Object.values(chart.options.scales || {})) {
    scale.ticks = { ...(scale.ticks || {}), color: css('--text-secondary') };
    scale.grid = { ...(scale.grid || {}), color: css('--grid') };
    scale.border = { color: css('--axis') };
    if (scale.title) scale.title.color = css('--text-secondary');
  }
}

const legendTop = { position: 'top', align: 'start', labels: { boxWidth: 12, boxHeight: 12, padding: 14 } };
const timeX = { ticks: { maxTicksLimit: 7, maxRotation: 0 }, grid: { display: false } };

const liveChart = new Chart($('#live-chart'), {
  type: 'bar',
  data: {
    labels: [],
    datasets: [
      { label: 'Allowed', data: [], backgroundColor: css('--series-7'), borderRadius: 2, barPercentage: 0.9, categoryPercentage: 0.95 },
      { label: 'Rejected (429)', data: [], backgroundColor: css('--series-8'), borderRadius: 2, barPercentage: 0.9, categoryPercentage: 0.95 },
    ],
  },
  options: {
    interaction: { mode: 'index', intersect: false },
    plugins: { legend: legendTop },
    scales: {
      x: { ...timeX, stacked: true },
      y: { stacked: true, beginAtZero: true, title: { display: true, text: 'requests / s' }, ticks: { precision: 0 } },
    },
  },
});

const cmpRateChart = new Chart($('#cmp-rate-chart'), {
  type: 'line',
  data: {
    labels: [],
    datasets: ALGORITHMS.map((a) => ({
      label: SHORT[a], data: [], borderColor: algoColor(a), backgroundColor: algoColor(a),
      borderWidth: 2, pointRadius: 0, pointHoverRadius: 5, tension: 0.2,
    })),
  },
  options: {
    interaction: { mode: 'index', intersect: false },
    plugins: { legend: legendTop },
    scales: { x: timeX, y: { beginAtZero: true, title: { display: true, text: 'allowed / s' }, ticks: { precision: 0 } } },
  },
});

const horizontalBar = (axisTitle, valueLabel) => ({
  type: 'bar',
  data: {
    labels: ALGORITHMS.map((a) => SHORT[a]),
    datasets: [{ data: ALGORITHMS.map(() => 0), backgroundColor: ALGORITHMS.map(algoColor), borderRadius: 4, borderSkipped: 'start', barPercentage: 0.7 }],
  },
  options: {
    indexAxis: 'y',
    plugins: { legend: { display: false }, tooltip: { callbacks: { label: (ctx) => valueLabel(ctx.parsed.x) } } },
    scales: {
      x: { beginAtZero: true, title: { display: true, text: axisTitle }, ticks: { precision: 0 } },
      y: { grid: { display: false } },
    },
  },
});
const cmpTotalChart = new Chart($('#cmp-total-chart'), horizontalBar('requests allowed', (v) => `${fmt.format(v)} allowed`));
const memoryChart = new Chart($('#memory-chart'), horizontalBar('bytes per client (average)', (v) => `${fmt.format(v)} bytes per client`));

const charts = [liveChart, cmpRateChart, cmpTotalChart, memoryChart];

function applyTheme() {
  liveChart.data.datasets[0].backgroundColor = css('--series-7');
  liveChart.data.datasets[1].backgroundColor = css('--series-8');
  cmpRateChart.data.datasets.forEach((ds, i) => { ds.borderColor = ds.backgroundColor = algoColor(ALGORITHMS[i]); });
  for (const c of [cmpTotalChart, memoryChart]) c.data.datasets[0].backgroundColor = ALGORITHMS.map(algoColor);
  charts.forEach((c) => { themeChart(c); c.update(); });
  if (state.active) { renderInfo(state.active); flow.setAlgorithm(state.active, INFO[state.active].name, algoColor(state.active)); }
}
applyTheme();
window.matchMedia('(prefers-color-scheme: dark)').addEventListener('change', applyTheme);

function pushPoint(chart, label, values) {
  chart.data.labels.push(label);
  values.forEach((v, i) => chart.data.datasets[i].data.push(v));
  if (chart.data.labels.length > HISTORY) {
    chart.data.labels.shift();
    chart.data.datasets.forEach((ds) => ds.data.shift());
  }
  chart.update();
}

// ================================================================== algorithm picker + reading panel

const fmtWindow = (w) => (typeof w === 'number' ? `${w} s` : String(w).replace('PT', '').toLowerCase());

async function loadAlgorithms() {
  const res = await fetch('/api/algorithm');
  const s = await res.json();
  state.config = s.config;
  const select = $('#algorithm');
  select.innerHTML = '';
  for (const a of s.available) {
    const opt = document.createElement('option');
    opt.value = a.id;
    opt.textContent = a.name;
    select.appendChild(opt);
  }
  const fw = s.config.fixedWindow;
  $('#policy').textContent = `limit ${fw.limit} per ${fmtWindow(fw.window)} per client`;
  state.active = null; // force a render even if an SSE message already set it before the config arrived
  setActive(s.active);
}

function setActive(algorithm) {
  if (state.active === algorithm) return;
  state.active = algorithm;
  $('#algorithm').value = algorithm;
  $('#live-title').textContent = INFO[algorithm].name;
  renderInfo(algorithm);
  flow.setAlgorithm(algorithm, INFO[algorithm].name, algoColor(algorithm));
  pollState();
}

$('#algorithm').addEventListener('change', async (e) => {
  const res = await fetch('/api/algorithm', {
    method: 'PUT', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ algorithm: e.target.value }),
  });
  if (res.ok) setActive(e.target.value);
});

function renderInfo(a) {
  const info = INFO[a];
  if (!info || !state.config) return;
  const list = (items) => items.map((i) => `<li>${i}</li>`).join('');
  $('#algo-info').innerHTML = `
    <div class="algo-head"><span class="swatch" style="background:${algoColor(a)}"></span><h2>About: ${info.name}</h2></div>
    <p class="algo-tagline">${info.tagline}</p>
    <p class="analogy">${info.analogy}</p>

    <h3>How it works</h3>
    <ol class="how">${list(info.steps)}</ol>

    <h3>Current settings</h3>
    <dl class="params">${info.params(state.config).map(([k, v]) => `<dt>${k}</dt><dd>${esc(v)}</dd>`).join('')}</dl>

    <h3>Trade-offs</h3>
    <div class="pros-cons">
      <ul class="pros">${list(info.strengths)}</ul>
      <ul class="cons">${list(info.weaknesses)}</ul>
    </div>

    <h3>What to look for</h3>
    <p class="muted">${info.watch}</p>

    <h3>Measured (peak vs limit, memory per client)</h3>
    <div class="measured">
      <div><b>${info.measured.edge}</b><span>window-edge</span></div>
      <div><b>${info.measured.steady}</b><span>steady 1.5×</span></div>
      <div><b>${info.measured.bytes}</b><span>Redis / client</span></div>
    </div>

    <h3>In Redis</h3>
    <p class="muted">${info.redis}</p>

    <p class="best-for"><b>Best for:</b> ${info.bestFor}</p>`;
}

// ================================================================== live state inspector

let pollTimer = null;
async function pollState() {
  clearTimeout(pollTimer);
  if (state.tab === 'live' && !document.hidden && state.active) {
    const client = $('#inspect-client').value.trim();
    if (/^[A-Za-z0-9_.-]{1,64}$/.test(client)) {
      try {
        const res = await fetch(`/api/inspect?clientId=${encodeURIComponent(client)}`);
        if (res.ok) renderState(await res.json());
      } catch { /* connection pill shows the outage */ }
    } else {
      $('#state-view').innerHTML = '<p class="error-line">Client ids are 1-64 letters, digits, _ . or -</p>';
    }
  }
  pollTimer = setTimeout(pollState, 500);
}
$('#inspect-client').addEventListener('input', pollState);
document.addEventListener('visibilitychange', pollState);

const pct = (v, max) => `${Math.max(0, Math.min(100, (100 * v) / max))}%`;
const gauge = (value, max, color, left = '0', right = max) => `
  <div class="gauge"><div class="gauge-fill" style="width:${pct(value, max)};background:${color}"></div></div>
  <div class="gauge-label"><span>${left}</span><span>${right}</span></div>`;

function renderState(s) {
  if (s.algorithm !== state.active) return; // stale response from before a switch
  const color = algoColor(s.algorithm);
  let html = '';
  switch (s.algorithm) {
    case 'TOKEN_BUCKET':
      html = `<div class="state-headline">${s.tokens.toFixed(1)} <span class="muted">of ${s.capacity} tokens</span></div>
        <div class="state-sub">${s.exists
          ? `Refills ${s.refillRatePerSecond}/s · ${s.tokens >= s.capacity ? 'full' : `full in ${fmt.format(s.msUntilFull)} ms`}`
          : 'No key yet: a new client starts with a full bucket'}</div>
        ${gauge(s.tokens, s.capacity, color, 'empty', `${s.capacity} (full)`)}`;
      break;
    case 'LEAKING_BUCKET':
      html = `<div class="state-headline">${s.level.toFixed(1)} <span class="muted">of ${s.capacity} queued</span></div>
        <div class="state-sub">Drains ${s.leakRatePerSecond}/s · ${s.level > 0
          ? `a new request would wait ${fmt.format(s.queueDelayMs)} ms` : 'queue empty, no waiting'}</div>
        ${gauge(s.level, s.capacity, color, 'empty', `${s.capacity} (full)`)}`;
      break;
    case 'FIXED_WINDOW':
      html = `<div class="state-headline">${s.count} <span class="muted">of ${s.limit} used this window</span></div>
        <div class="state-sub">Counter resets in ${fmt.format(s.msUntilReset)} ms</div>
        ${gauge(s.count, s.limit, color, '0', `${s.limit} (limit)`)}
        <div class="counter-row"><span>Window</span>
          <div class="gauge"><div class="gauge-fill" style="width:${pct(s.elapsedMs, s.windowMs)};background:${css('--axis')}"></div></div>
          <span class="num">${Math.round((100 * s.elapsedMs) / s.windowMs)}%</span></div>`;
      break;
    case 'SLIDING_WINDOW_LOG': {
      const dots = s.entryAgesMs.map((age) =>
        `<span class="dot" style="left:${pct(s.windowMs - age, s.windowMs)};background:${color}" title="${age} ms ago"></span>`).join('');
      html = `<div class="state-headline">${s.count} <span class="muted">of ${s.limit} in the last ${fmt.format(s.windowMs)} ms</span></div>
        <div class="state-sub">${s.count >= s.limit
          ? `Full: next slot frees in ${fmt.format(Math.max(0, s.msUntilOldestExpires))} ms`
          : `${s.limit - s.count} slot(s) free`}${s.logRejected ? ' · rejected attempts are logged too' : ''}</div>
        <div class="timeline">${dots}</div>
        <div class="gauge-label"><span>−${fmt.format(s.windowMs)} ms (falls off)</span><span>now</span></div>`;
      break;
    }
    case 'SLIDING_WINDOW_COUNTER':
      html = `<div class="state-headline">${s.estimate.toFixed(1)} <span class="muted">of ${s.limit} estimated</span></div>
        <div class="state-sub">${Math.round((100 * s.elapsedMs) / s.windowMs)}% into the current window</div>
        <div class="counter-row"><span>Previous</span>
          <div class="gauge"><div class="gauge-fill" style="width:${pct(s.previous, s.limit)};background:${color};opacity:0.35"></div>
            <div class="gauge-fill" style="width:${pct(s.previous * s.previousWeight, s.limit)};background:${color}"></div></div>
          <span class="num">${s.previous} × ${s.previousWeight.toFixed(2)}</span></div>
        <div class="counter-row"><span>Current</span>
          <div class="gauge"><div class="gauge-fill" style="width:${pct(s.current, s.limit)};background:${color}"></div></div>
          <span class="num">${s.current}</span></div>
        <div class="formula">${s.previous} × ${s.previousWeight.toFixed(2)} + ${s.current} = <b>${s.estimate.toFixed(2)}</b>
          ${s.estimate + 1 <= s.limit ? '→ next request allowed' : '→ next request <b>rejected</b>'}</div>`;
      break;
  }
  $('#state-view').innerHTML = html;
  $('#state-key').innerHTML = s.key ? `Redis key: <code>${esc(s.key)}</code>` : '';
}

// ================================================================== simulator

const PRESETS = {
  gentle: { mode: 'LIVE', pattern: 'STEADY', requestsPerSecond: 8, durationSeconds: 30 },
  steady: { mode: 'LIVE', pattern: 'STEADY', requestsPerSecond: 15, durationSeconds: 30 },
  burst: { mode: 'LIVE', pattern: 'BURST', burstSize: 20, burstIntervalMs: 2000, durationSeconds: 30 },
  edge: { mode: 'LIVE', pattern: 'WINDOW_EDGE_BURST', durationSeconds: 30 },
};
let runningPreset = null;

async function post(url, body) {
  const res = await fetch(url, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: body ? JSON.stringify(body) : undefined,
  });
  const err = $('#sim-error');
  if (!res.ok) {
    const payload = await res.json().catch(() => ({}));
    err.textContent = payload.error || `Request failed (${res.status})`;
    err.hidden = false;
  } else {
    err.hidden = true;
  }
  return res;
}

$$('.preset').forEach((b) => b.addEventListener('click', async () => {
  const res = await post('/api/simulator/start', PRESETS[b.dataset.preset]);
  if (res.ok) {
    runningPreset = b.dataset.preset;
    if ($('#inspect-client').value === 'you') { $('#inspect-client').value = 'client-1'; pollState(); }
  }
}));
$('#stop').addEventListener('click', () => post('/api/simulator/stop'));
$('#sim-form').addEventListener('submit', (e) => {
  e.preventDefault();
  const cfg = {};
  for (const [k, v] of new FormData(e.target).entries()) {
    if (v !== '') cfg[k] = ['mode', 'pattern'].includes(k) ? v : Number(v);
  }
  runningPreset = null;
  post('/api/simulator/start', cfg);
});

function renderSimulator(s) {
  const running = !!(s && s.running);
  $('#stop').disabled = !running;
  $$('.preset').forEach((b) => {
    b.disabled = running;
    b.classList.toggle('running', running && b.dataset.preset === runningPreset);
  });
  $('#compare').disabled = running;
  $('#mem-measure').disabled = running;

  if (!s || !s.runId) {
    $('#sim-status').textContent = 'Simulator idle. Pick a preset to start.';
    $('#kpi-sim').textContent = 'Idle';
    return;
  }
  const c = s.config;
  const what = `${c.pattern.replaceAll('_', ' ').toLowerCase()}, ${c.clients} clients`;
  const secs = (s.elapsedMs / 1000).toFixed(0);
  $('#kpi-sim').textContent = running ? `▶ ${c.mode === 'COMPARISON' ? 'Comparing' : 'Running'} ${secs} s` : 'Idle';
  $('#sim-status').textContent = `${running ? 'Running' : 'Finished'}: ${c.mode === 'COMPARISON' ? 'comparison' : 'live'} · ${what} · `
    + `${fmt.format(s.sent)} requests sent${s.errors ? `, ${fmt.format(s.errors)} errors` : ''} · ${secs}`
    + `${c.durationSeconds ? ` / ${c.durationSeconds}` : ''} s`;

  if (c.mode === 'COMPARISON') {
    $('#cmp-status').textContent = running ? `Running… ${secs} / ${c.durationSeconds} s` : 'Finished. Report below.';
    if (state.lastRunning && !running && s.runId === state.lastRunId) loadReport();
  }
  if (!running) runningPreset = null;
  state.lastRunId = s.runId;
  state.lastRunning = running;
}

// ================================================================== request tester

async function sendOne(clientId) {
  const started = performance.now();
  try {
    const res = await fetch('/api/resource', { headers: { 'X-Client-Id': clientId }, cache: 'no-store' });
    return {
      at: new Date(), status: res.status, ms: Math.round(performance.now() - started),
      remaining: res.headers.get('X-RateLimit-Remaining'), retry: res.headers.get('Retry-After'),
      retryMs: res.headers.get('X-RateLimit-Retry-After-Ms'), delay: res.headers.get('X-RateLimit-Queue-Delay-Ms'),
    };
  } catch {
    return { at: new Date(), status: 0, ms: Math.round(performance.now() - started) };
  }
}

function logResults(results) {
  const tbody = $('#tester-log tbody');
  tbody.querySelector('.empty')?.remove();
  for (const r of results) {
    const tr = document.createElement('tr');
    const label = r.status === 200 ? '<span class="status ok">200 OK</span>'
      : r.status === 429 ? '<span class="status limited">429 Too Many</span>'
      : `<span class="status limited">${r.status || 'network error'}</span>`;
    tr.innerHTML = `<td>${r.at.toLocaleTimeString([], { hour12: false })}.${String(r.at.getMilliseconds()).padStart(3, '0')}</td>`
      + `<td>${label}</td><td class="num">${r.remaining ?? '–'}</td>`
      + `<td class="num">${r.retry ? `${r.retry} s <span class="muted">(${r.retryMs} ms)</span>` : '–'}</td>`
      + `<td class="num">${r.delay ? `${r.delay} ms` : '–'}</td><td class="num">${r.ms} ms</td>`;
    tbody.prepend(tr);
  }
  while (tbody.rows.length > 100) tbody.deleteRow(-1);
}

function testerClient() {
  const id = $('#tester-client').value.trim();
  if (!/^[A-Za-z0-9_.-]{1,64}$/.test(id)) { alertLine('Client ids are 1-64 letters, digits, _ . or -'); return null; }
  if ($('#inspect-client').value !== id) { $('#inspect-client').value = id; pollState(); }
  return id;
}
function alertLine(msg) { const e = $('#sim-error'); e.textContent = msg; e.hidden = false; }

$('#send-one').addEventListener('click', async () => {
  const id = testerClient();
  if (id) logResults([await sendOne(id)]);
});
$('#send-burst').addEventListener('click', async () => {
  const id = testerClient();
  if (!id) return;
  const results = await Promise.all(Array.from({ length: 15 }, () => sendOne(id)));
  logResults(results.sort((a, b) => a.at - b.at));
});
$('#clear-log').addEventListener('click', () => {
  $('#tester-log tbody').innerHTML = '<tr class="empty"><td colspan="6">Log cleared.</td></tr>';
});

// ================================================================== comparison

$('#compare').addEventListener('click', async () => {
  const res = await post('/api/simulator/compare', {
    pattern: $('#cmp-pattern').value, durationSeconds: Number($('#cmp-duration').value),
  });
  if (res.ok) {
    $('#cmp-status').textContent = 'Starting…';
    $('#report').hidden = true;
  } else {
    $('#cmp-status').textContent = 'Could not start: stop the running simulation first (Live tab).';
  }
});

async function loadReport() {
  const res = await fetch('/api/simulator/compare/report');
  if (res.status !== 200) return;
  const r = await res.json();
  const tbody = $('#report tbody');
  tbody.innerHTML = '';
  for (const a of r.algorithms) {
    const scale = Math.max(2 * a.limit, a.peakInWindow);
    const over = a.peakInWindow > a.limit;
    const tr = document.createElement('tr');
    tr.innerHTML = `<td><span class="swatch" style="background:${algoColor(a.algorithm)}"></span>${esc(a.name)}</td>`
      + `<td class="num">${fmt.format(a.allowed)}</td><td class="num">${fmt.format(a.rejected)}</td>`
      + `<td class="num">${a.allowedPercent.toFixed(1)}%</td>`
      + `<td><div class="peak-cell"><div class="peak-track">`
      + `<div class="peak-fill" style="width:${pct(a.peakInWindow, scale)};background:${algoColor(a.algorithm)}"></div>`
      + `<div class="peak-limit" style="left:${pct(a.limit, scale)}" title="limit ${a.limit}"></div></div>`
      + `<span class="peak-text ${over ? 'over' : ''}">${a.peakInWindow} / ${a.limit} (${a.peakVsLimit.toFixed(2)}×)</span></div></td>`
      + `<td class="num">${a.peakKeysPerClient}</td><td class="num">${fmt.format(a.peakBytesPerClient)}</td>`;
    tbody.appendChild(tr);
  }
  $('#report-md').textContent = r.markdown;
  $('#report').hidden = false;
}


// ================================================================== Redis memory tab

const MEM_PROFILE = {
  TOKEN_BUCKET: ['1 hash {tokens, ts}', 'No, O(1)'],
  LEAKING_BUCKET: ['1 hash {level, ts}', 'No, O(1)'],
  FIXED_WINDOW: ['1 integer counter per window', 'No, O(1)'],
  SLIDING_WINDOW_LOG: ['1 sorted set, an entry per request in the window', 'Yes, O(requests per window)'],
  SLIDING_WINDOW_COUNTER: ['2 integer counters (current + previous window)', 'No, O(1)'],
};
let lastMemory = null;
const hexAlpha = (hex, a) => { const n = parseInt(hex.replace('#', ''), 16); return `rgba(${n >> 16}, ${(n >> 8) & 255}, ${n & 255}, ${a})`; };

const ago = (ms) => {
  const s = Math.round(ms / 1000);
  if (s < 60) return `${s} s ago`;
  if (s < 3600) return `${Math.round(s / 60)} min ago`;
  return `${Math.round(s / 3600)} h ago`;
};
const bytesHuman = (b) => (b >= 1e9 ? `${(b / 1e9).toFixed(1)} GB` : b >= 1e6 ? `${(b / 1e6).toFixed(0)} MB` : b >= 1e3 ? `${(b / 1e3).toFixed(0)} kB` : `${b} B`);

/** Per algorithm: the live measurement if it has keys now, else the last one seen (or null). */
function memoryRows(m) {
  const now = Object.fromEntries((m.byAlgorithm || []).map((x) => [x.algorithm, x]));
  return ALGORITHMS.map((a) => {
    if (now[a] && now[a].clients > 0) return { a, mem: now[a], live: true, at: m.timestamp };
    const seen = m.lastSeen && m.lastSeen[a];
    return seen ? { a, mem: seen.memory, live: false, at: seen.measuredAt } : { a, mem: null, live: false, at: null };
  });
}

function renderMemory(m) {
  lastMemory = m;
  const err = $('#memory-error');
  err.hidden = !m.error;
  err.textContent = m.error || '';
  const rows = memoryRows(m);
  const liveCount = rows.filter((r) => r.live).length;
  const seenCount = rows.filter((r) => r.mem).length;

  // status banner
  const title = $('#mem-status-title');
  const text = $('#mem-status-text');
  if (liveCount > 0) {
    title.textContent = `Live: ${liveCount} algorithm${liveCount > 1 ? 's have' : ' has'} keys in Redis right now`;
    text.textContent = 'Measured every 2 s. Bars and tables below are live.';
  } else if (seenCount > 0) {
    title.textContent = 'Nothing in Redis right now. Showing the last measurements';
    text.textContent = 'Keys expire about a second after a client goes quiet, so idle clients cost nothing. '
      + 'Click "Measure all five" for a fresh side-by-side reading.';
  } else {
    title.textContent = 'No measurements yet';
    text.textContent = 'Click "Measure all five" (or start any traffic) and the numbers appear within a few seconds.';
  }

  // chart: solid = live, faded = last seen
  memoryChart.data.datasets[0].data = rows.map((r) => (r.mem ? r.mem.avgBytesPerClient : 0));
  memoryChart.data.datasets[0].backgroundColor = rows.map((r) => {
    const c = algoColor(r.a);
    return r.live ? c : hexAlpha(c, 0.35);
  });
  memoryChart.options.plugins.tooltip.callbacks.label = (ctx) => {
    const r = rows[ctx.dataIndex];
    if (!r.mem) return 'not measured yet';
    return `${fmt.format(r.mem.avgBytesPerClient)} bytes per client · ${r.live ? 'live' : `last seen ${ago(Date.now() - r.at)}`}`;
  };
  memoryChart.update();

  // profile table
  $('#mem-profile tbody').innerHTML = rows.map((r) => {
    const [stores, grows] = MEM_PROFILE[r.a];
    const measured = !r.mem ? '<span class="muted">not yet</span>'
      : r.live ? '<span class="status ok">live</span>' : `<span class="muted">${ago(Date.now() - r.at)}</span>`;
    return `<tr><td><span class="swatch" style="background:${algoColor(r.a)}"></span>${INFO[r.a].name}</td>`
      + `<td>${stores}</td><td class="num">${r.mem ? r.mem.avgKeysPerClient : '–'}</td>`
      + `<td class="num">${r.mem ? fmt.format(r.mem.avgBytesPerClient) : '–'}</td>`
      + `<td>${grows.startsWith('Yes') ? `<b>${grows}</b>` : grows}</td><td>${measured}</td></tr>`;
  }).join('');

  renderScale();

  // clients in Redis right now
  const tbody = $('#memory-table tbody');
  tbody.innerHTML = m.topClients && m.topClients.length
    ? m.topClients.map((c) => `<tr><td><span class="swatch" style="background:${algoColor(c.algorithm)}"></span>${SHORT[c.algorithm]}</td>`
      + `<td>${esc(c.clientId)}</td><td class="num">${c.keys}</td><td class="num">${fmt.format(c.bytes)}</td></tr>`).join('')
    : '<tr class="empty"><td colspan="4">No rate-limiter keys in Redis right now. Every key has expired.</td></tr>';
}

function renderScale() {
  if (!lastMemory) return;
  const n = Number($('#mem-clients').value);
  $('#mem-scale tbody').innerHTML = memoryRows(lastMemory).map((r) => {
    const per = r.mem ? r.mem.avgBytesPerClient : null;
    return `<tr><td><span class="swatch" style="background:${algoColor(r.a)}"></span>${SHORT[r.a]}</td>`
      + `<td class="num">${per ? fmt.format(per) : '–'}</td><td class="num">${per ? `<b>${bytesHuman(per * n)}</b>` : '–'}</td></tr>`;
  }).join('');
}
$('#mem-clients').addEventListener('change', renderScale);

$('#mem-measure').addEventListener('click', async () => {
  const res = await post('/api/simulator/compare', { pattern: 'STEADY', durationSeconds: 10 });
  $('#mem-status-text').textContent = res.ok
    ? 'Measuring: 5 clients at 15 req/s through all five algorithms for 10 s…'
    : 'Could not start: another simulation is running. Stop it on the Live tab first.';
});
// ================================================================== SSE stream

function connect() {
  const pill = $('#connection');
  const source = new EventSource('/api/stream');
  source.onopen = () => { pill.textContent = 'Live'; pill.className = 'pill ok'; };
  source.onerror = () => { pill.textContent = 'Reconnecting…'; pill.className = 'pill down'; };

  source.addEventListener('metrics', (e) => {
    const m = JSON.parse(e.data);
    const label = new Date(m.timestamp).toLocaleTimeString([], { hour12: false });
    pushPoint(liveChart, label, [m.live.allowed, m.live.rejected]);
    flow.onMetrics(m);
    pushPoint(cmpRateChart, label, ALGORITHMS.map((a) => m.comparison[a].allowed));
    cmpTotalChart.data.datasets[0].data = ALGORITHMS.map((a) => m.comparisonTotals[a].allowed);
    cmpTotalChart.update();

    $('#kpi-allowed').textContent = fmt.format(m.live.allowed);
    $('#kpi-rejected').textContent = fmt.format(m.live.rejected);
    state.liveWindow.push(m.live);
    if (state.liveWindow.length > 10) state.liveWindow.shift();
    const tot = state.liveWindow.reduce((acc, x) => ({ a: acc.a + x.allowed, r: acc.r + x.rejected }), { a: 0, r: 0 });
    $('#kpi-rate').textContent = tot.a + tot.r === 0 ? '–' : `${Math.round((100 * tot.r) / (tot.a + tot.r))}%`;

    setActive(m.activeAlgorithm); // another tab or curl may have switched it
    renderSimulator(m.simulator);
  });

  source.addEventListener('memory', (e) => renderMemory(JSON.parse(e.data)));
}

// ================================================================== boot

loadAlgorithms().catch(() => { $('#connection').textContent = 'API unreachable'; $('#connection').className = 'pill down'; });
loadReport();
connect();
pollState();

// Deep links: http://localhost:8081/#design opens the System design tab.
const TABS = ['live', 'design', 'code', 'compare', 'memory', 'guide'];
// #design, #memory, … and #code/<stop-id> for a specific Code tour stop
const fromHash = () => {
  const [t, stop] = location.hash.slice(1).split('/');
  if (!TABS.includes(t)) return;
  state.tourStop = stop || null;
  if (t === 'code' && state.tab === 'code') window.CodeTour.show(stop); // already on the tab: just change stop
  else showTab(t);
};
// numbered steps in the System design diagram open the code behind them
$$('.flow-step[data-tour]').forEach((g) => {
  g.setAttribute('role', 'link');
  g.setAttribute('tabindex', '0');
  g.setAttribute('aria-label', 'Show the code for this step');
  const go = () => { location.hash = `code/${g.dataset.tour}`; };
  g.addEventListener('click', go);
  g.addEventListener('keydown', (e) => { if (e.key === 'Enter') go(); });
});
window.addEventListener('hashchange', fromHash);
$$('.tab-btn').forEach((b) => b.addEventListener('click', () => history.replaceState(null, '', `#${b.dataset.tab}`)));
fromHash();
