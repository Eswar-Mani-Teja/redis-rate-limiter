/*
 * Animated system-design diagram: one dot per real request, driven by the live metrics stream.
 * Exposes window.FlowDiagram = { onMetrics(metricsEvent), setAlgorithm(id, name, color), setVisible(bool) }.
 */
(() => {
  'use strict';

  const MAX_DOTS_PER_SECOND = 60; // above this, each dot stands for several requests
  const TRAVEL_MS = 1400;
  const SCRIPTS = {
    TOKEN_BUCKET: ['token_bucket.lua', 'HASH {tokens, ts}'],
    LEAKING_BUCKET: ['leaking_bucket.lua', 'HASH {level, ts}'],
    FIXED_WINDOW: ['fixed_window.lua', 'STRING counter per window'],
    SLIDING_WINDOW_LOG: ['sliding_window_log.lua', 'ZSET of timestamps'],
    SLIDING_WINDOW_COUNTER: ['sliding_window_counter.lua', '2 STRING counters'],
  };

  const svg = document.getElementById('flow-svg');
  if (!svg) return;
  const NS = 'http://www.w3.org/2000/svg';
  const layer = svg.querySelector('#flow-dots');
  const paths = { allowed: svg.querySelector('#path-allowed'), rejected: svg.querySelector('#path-rejected') };
  // Measured lazily: a path inside a hidden tab can report length 0.
  const lengthCache = {};
  const lengthOf = (key, path) => (lengthCache[key] ||= path.getTotalLength());
  const metricPath = svg.querySelector('#path-metrics');


  let dots = [];
  let visible = false;
  let rafId = null;

  function spawn(kind, delay) {
    const c = document.createElementNS(NS, 'circle');
    c.setAttribute('r', kind === 'metric' ? 4 : 5);
    c.setAttribute('class', `flow-dot ${kind}`);
    c.style.opacity = '0';
    layer.appendChild(c);
    dots.push({ el: c, kind, start: performance.now() + delay });
  }

  function frame(now) {
    dots = dots.filter((d) => {
      const t = (now - d.start) / (d.kind === 'metric' ? 900 : TRAVEL_MS);
      if (t < 0) return true;
      if (t >= 1) { d.el.remove(); return false; }
      const path = d.kind === 'metric' ? metricPath : paths[d.kind];
      const len = lengthOf(d.kind, path);
      const p = path.getPointAtLength(len * t);
      d.el.setAttribute('cx', p.x);
      d.el.setAttribute('cy', p.y);
      d.el.style.opacity = t > 0.92 ? String((1 - t) / 0.08) : '1';
      return true;
    });
    rafId = visible ? requestAnimationFrame(frame) : null;
  }


  /**
   * Shrink any label that doesn't fit inside its box. Fonts differ between systems, so measure in the
   * browser instead of trusting the layout. Text measures 0 while the tab is hidden, so call this when visible.
   */
  function fitText() {
    if (!visible) return;
    svg.querySelectorAll('.flow-node').forEach((node) => {
      const box = node.querySelector('rect');
      const bx = Number(box.getAttribute('x'));
      const bw = Number(box.getAttribute('width'));
      const pad = 12;
      node.querySelectorAll('text').forEach((t) => {
        t.style.fontSize = ''; // back to the stylesheet size before measuring
        const len = t.getComputedTextLength();
        if (!len) return;
        const x = Number(t.getAttribute('x'));
        const available = t.classList.contains('left') ? bx + bw - pad - x : bw - 2 * pad;
        if (len > available) {
          const size = parseFloat(getComputedStyle(t).fontSize);
          t.style.fontSize = `${Math.max(8, (size * available) / len).toFixed(2)}px`;
        }
      });
    });
  }
  function text(id, value) {
    const el = document.getElementById(id);
    if (el) el.textContent = value;
  }

  window.FlowDiagram = {
    onMetrics(m) {
      const { allowed, rejected } = m.live;
      text('flow-allowed-rate', `${allowed} / s`);
      text('flow-rejected-rate', `${rejected} / s`);
      text('flow-total-rate', `${allowed + rejected} req/s in`);
      if (!visible) return;
      const total = allowed + rejected;
      const scale = Math.max(1, Math.ceil(total / MAX_DOTS_PER_SECOND));
      text('flow-scale', scale > 1 ? `each dot ≈ ${scale} requests` : 'each dot = 1 request');
      const a = Math.round(allowed / scale);
      const r = Math.round(rejected / scale);
      const n = a + r;
      // Spread this second's requests over the next second, interleaved in random order.
      const kinds = [...Array(a).fill('allowed'), ...Array(r).fill('rejected')].sort(() => Math.random() - 0.5);
      kinds.forEach((k, i) => spawn(k, (1000 * i) / Math.max(1, n)));
      spawn('metric', 0); // the per-second metrics push to this dashboard
      if (!rafId) rafId = requestAnimationFrame(frame);
    },
    setAlgorithm(id, name, color) {
      const [script, structure] = SCRIPTS[id] || ['', ''];
      text('flow-algo-name', name);
      text('flow-script', script);
      fitText();
      text('flow-structure', structure);
      const sw = document.getElementById('flow-algo-swatch');
      if (sw) sw.style.fill = color; // inline style beats the .flow-node rect rule
    },
    setVisible(v) {
      visible = v;
      if (!v) {
        dots.forEach((d) => d.el.remove());
        dots = [];
      } else if (!rafId) {
        rafId = requestAnimationFrame(frame);
      }
      if (v) requestAnimationFrame(fitText); // after layout, so text can be measured
    },
  };
})();
