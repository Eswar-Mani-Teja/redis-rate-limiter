/*
 * Code tour tab: real excerpts of this project's source (served by GET /api/code-tour, cut from the actual files),
 * each with a "say it like this" script. Exposes window.CodeTour = { show(stopId) }.
 */
(() => {
  'use strict';

  const list = document.getElementById('tour-list');
  const view = document.getElementById('tour-stop');
  if (!list || !view) return;

  let stops = null;
  let loading = null;
  let current = null;

  const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

  // ---------------------------------------------------------------- tiny syntax highlighter (one line at a time)
  const KEYWORDS = {
    java: 'public protected private static final class interface record return if else for new throws throw try catch void boolean long int double var this null true false extends implements import package',
    lua: 'local if then else elseif end return and or not nil true false function for in do while',
    js: 'const let var function return if else new true false null undefined async await',
  };
  const KW = Object.fromEntries(Object.entries(KEYWORDS).map(([k, v]) => [k, new Set(v.split(' '))]));
  const TOKEN = {
    // groups: 1 comment, 2 string, 3 annotation (Java only), 4 number, 5 word
    java: /(\/\/.*$|\/\*.*?\*\/|^\s*\/?\*.*$)|("(?:\\.|[^"\\])*")|(@\w+)|(\b\d[\d_]*(?:\.\d+)?L?\b)|([A-Za-z_]\w*)/g,
    lua: /(--.*$)|('(?:\\.|[^'\\])*'|"(?:\\.|[^"\\])*")|(?!)()|(\b\d+(?:\.\d+)?\b)|([A-Za-z_]\w*)/g,
    js: /(\/\/.*$)|('(?:\\.|[^'\\])*'|"(?:\\.|[^"\\])*"|`(?:\\.|[^`\\])*`)|(?!)()|(\b\d+(?:\.\d+)?\b)|([A-Za-z_$][\w$]*)/g,
  };

  function paint(line, lang) {
    const re = new RegExp(TOKEN[lang].source, 'g');
    let out = '';
    let last = 0;
    for (let m; (m = re.exec(line));) {
      if (m[0] === '') { re.lastIndex++; continue; }
      out += esc(line.slice(last, m.index));
      const [tok, com, str, ann, num, word] = m;
      if (com) out += `<span class="c-com">${esc(tok)}</span>`;
      else if (str) out += `<span class="c-str">${esc(tok)}</span>`;
      else if (ann) out += `<span class="c-ann">${esc(tok)}</span>`;
      else if (num) out += `<span class="c-num">${esc(tok)}</span>`;
      else if (word && KW[lang].has(word)) out += `<span class="c-kw">${esc(tok)}</span>`;
      else if (word && /^[A-Z]/.test(word) && lang !== 'lua') out += `<span class="c-type">${esc(tok)}</span>`;
      else out += esc(tok);
      last = m.index + tok.length;
    }
    return out + esc(line.slice(last));
  }

  // ---------------------------------------------------------------- rendering
  function renderList() {
    const groups = [];
    stops.forEach((s) => {
      let g = groups.find((x) => x.name === s.group);
      if (!g) groups.push((g = { name: s.group, stops: [] }));
      g.stops.push(s);
    });
    list.innerHTML = groups.map((g) => `<h3>${esc(g.name)}</h3><ol class="tour-links">${g.stops.map((s) =>
      `<li><a href="#code/${s.id}" data-stop="${s.id}">${s.step ? `<span class="tour-step">${s.step}</span>` : ''}<span class="tour-title">${esc(s.title)}</span><span class="place-dots">${placeDots(s)}</span></a></li>`).join('')}</ol>`).join('')
      + `<div class="place-legend">${Object.entries(PLACES).map(([k, v]) => `<span><span class="place-dot where-${k}"></span>${v}</span>`).join('')}</div>`;
  }

  function excerptHtml(e) {
    const name = e.file.split('/').pop();
    const last = e.firstLine + e.code.length - 1;
    const hl = new Set(e.highlight);
    const lines = e.code.map((l, i) =>
      `<span class="ln${hl.has(i) ? ' hl' : ''}" data-n="${e.firstLine + i}">${paint(l, e.language) || ' '}</span>`).join('');
    return `<figure class="excerpt">
      <div class="where where-${e.runsIn}">
        <span class="where-place">${PLACES[e.runsIn]}</span>
        <span class="where-component">${esc(e.component)}</span>
        <span class="where-detail">in the diagram: <b>${esc(e.partOf)}</b></span>
        <span class="where-detail">runs: <b>${esc(e.when)}</b></span>
      </div>
      <pre class="code"><code>${lines}</code></pre>
      <figcaption class="muted small"><span title="${esc(e.file)}">${esc(e.file)}</span> · lines ${e.firstLine}–${last}</figcaption>
    </figure>`;
  }

  /** Where each excerpt executes. Matches runsIn in code-tour.json. */
  const PLACES = { app: 'Spring Boot app · JVM', redis: 'Inside Redis · Lua', browser: 'Your browser · JS', test: 'JUnit test' };
  const placeDots = (s) => [...new Set(s.excerpts.map((e) => e.runsIn))]
    .map((p) => `<span class="place-dot where-${p}" title="${PLACES[p]}"></span>`).join('');

  function render(id) {
    const i = Math.max(0, stops.findIndex((s) => s.id === id));
    const s = stops[i];
    current = s.id;
    const prev = stops[i - 1];
    const next = stops[i + 1];
    view.innerHTML = `
      <header class="tour-head">
        <div><p class="eyebrow">${esc(s.group)}${s.step ? ` · step ${s.step} in the diagram` : ''} · ${i + 1} of ${stops.length}</p>
          <h2>${esc(s.title)}</h2></div>
        <div class="tour-pager">
          <a class="btn" ${prev ? `href="#code/${prev.id}"` : 'aria-disabled="true"'}>← Prev</a>
          <a class="btn primary" ${next ? `href="#code/${next.id}"` : 'aria-disabled="true"'}>Next →</a>
        </div>
      </header>
      <blockquote class="say-it"><b>Say it like this</b><br>${esc(s.sayIt)}</blockquote>
      ${s.excerpts.map(excerptHtml).join('')}
      ${s.points && s.points.length ? `<h3>What to point at</h3><ul class="tour-points">${s.points.map((p) => `<li>${p}</li>`).join('')}</ul>` : ''}
      <p class="muted small">Highlighted lines are the ones the explanation refers to. The code is cut from the real files when the
        app starts, so it always matches the source.</p>`;
    list.querySelectorAll('[data-stop]').forEach((a) => a.classList.toggle('active', a.dataset.stop === s.id));
  }

  function load() {
    loading ||= fetch('/api/code-tour')
      .then((r) => { if (!r.ok) throw new Error(`HTTP ${r.status}`); return r.json(); })
      .then((data) => { stops = data; renderList(); })
      .catch((err) => { loading = null; list.innerHTML = `<p class="error-line">Could not load the code tour: ${esc(err.message)}</p>`; throw err; });
    return loading;
  }

  window.CodeTour = {
    /** Shows a stop (or the current/first one when id is empty). Loads the tour on first use. */
    show(id) {
      load().then(() => render(id || current || stops[0].id)).catch(() => {});
    },
  };
})();
