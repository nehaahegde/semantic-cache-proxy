/*!
 * SemCache savings widget - drop-in popup showing cost / LLM-usage reduction.
 * <script src="https://YOUR-HOST/semcache-widget.js"></script>
 * Optional attributes: data-endpoint, data-position="left|right", data-refresh="10" (seconds), data-title
 */
(function () {
  var tag = document.currentScript;
  var attr = function (n, d) { return (tag && tag.getAttribute(n)) || d; };
  var endpoint = attr('data-endpoint', tag && tag.src
      ? new URL('semcache/public-stats', tag.src.replace(/[^\/]*$/, '')).href
      : '/semcache/public-stats');
  var side = attr('data-position', 'right') === 'left' ? 'left' : 'right';
  var refreshMs = Math.max(2, parseInt(attr('data-refresh', '10'), 10)) * 1000;
  var title = attr('data-title', 'AI Cache Savings');

  var host = document.createElement('div');
  host.style.cssText = 'position:fixed;bottom:20px;' + side + ':20px;z-index:2147483000;';
  document.body.appendChild(host);
  var root = host.attachShadow({ mode: 'open' });

  root.innerHTML = '<style>' +
    ':host{all:initial}*{box-sizing:border-box;font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif}' +
    '.fab{display:flex;align-items:center;gap:6px;border:0;border-radius:999px;padding:10px 16px;cursor:pointer;' +
    'background:#0f766e;color:#fff;font-size:14px;font-weight:600;box-shadow:0 4px 14px rgba(0,0,0,.25)}' +
    '.fab:hover{background:#115e59}' +
    '.panel{display:none;position:absolute;bottom:52px;' + side + ':0;width:340px;max-width:92vw;max-height:80vh;overflow:auto;' +
    'background:#fff;color:#111827;border-radius:14px;box-shadow:0 10px 40px rgba(0,0,0,.3);padding:16px}' +
    '.panel.open{display:block}' +
    '.hd{display:flex;justify-content:space-between;align-items:center;margin-bottom:10px}' +
    '.hd h3{margin:0;font-size:15px}.x{border:0;background:none;font-size:20px;cursor:pointer;color:#6b7280}' +
    '.hero{background:#ecfdf5;border-radius:10px;padding:12px;text-align:center;margin-bottom:12px}' +
    '.hero b{display:block;font-size:34px;color:#047857;line-height:1.1}.hero span{font-size:12px;color:#065f46}' +
    '.bar{margin:10px 0}.bar .l{display:flex;justify-content:space-between;font-size:12px;color:#374151;margin-bottom:3px}' +
    '.track{height:8px;background:#e5e7eb;border-radius:4px;overflow:hidden}.fill{height:100%;background:#0f766e;width:0;transition:width .6s}' +
    '.grid{display:grid;grid-template-columns:1fr 1fr;gap:8px;margin:12px 0}' +
    '.card{background:#f3f4f6;border-radius:8px;padding:8px}.card b{display:block;font-size:16px}.card span{font-size:11px;color:#6b7280}' +
    '.note{font-size:11px;color:#6b7280;margin:-4px 0 8px}' +
    'h4{margin:12px 0 6px;font-size:12px;text-transform:uppercase;letter-spacing:.05em;color:#6b7280}' +
    'ul{margin:0;padding-left:18px;font-size:12.5px;line-height:1.6;color:#374151}' +
    '.ft{margin-top:10px;font-size:11px;color:#9ca3af;text-align:center}' +
    '</style>' +
    '<button class="fab" aria-expanded="false">&#9889; Savings <span id="fabpct"></span></button>' +
    '<div class="panel" role="dialog" aria-label="' + title + '">' +
    '<div class="hd"><h3>' + title + '</h3><button class="x" aria-label="Close">&times;</button></div>' +
    '<div class="hero"><b id="cost">--</b><span>reduction in LLM cost</span></div>' +
    '<div class="bar"><div class="l"><span>LLM calls avoided</span><span id="callsv">--</span></div><div class="track"><div class="fill" id="callsb"></div></div></div>' +
    '<div class="bar"><div class="l"><span>Faster responses</span><span id="latv">--</span></div><div class="track"><div class="fill" id="latb"></div></div></div>' +
    '<div class="bar"><div class="l"><span>Cache hit rate</span><span id="hitv">--</span></div><div class="track"><div class="fill" id="hitb"></div></div></div>' +
    '<div class="grid">' +
    '<div class="card"><b id="money">--</b><span>estimated money saved</span></div>' +
    '<div class="card"><b id="tok">--</b><span>tokens saved</span></div>' +
    '<div class="card"><b id="ms">--</b><span>cached vs LLM response</span></div>' +
    '<div class="card"><b id="avoid">--</b><span>LLM calls avoided</span></div></div>' +
    '<div class="note" id="setup" style="display:none"></div>' +
    '<h4>Why it matters</h4><ul>' +
    '<li>Answers repeated questions in milliseconds</li>' +
    '<li>Lower LLM bill and fewer rate-limit errors</li>' +
    '<li>Consistent answers to equivalent questions</li>' +
    '<li>Verified locally: no extra judge-LLM costs</li>' +
    '<li>Adapts automatically as user questions change</li></ul>' +
    '<div class="ft" id="ft">Waiting for data&hellip;</div></div>';

  var $ = function (id) { return root.getElementById(id); };
  var panel = root.querySelector('.panel'), fab = root.querySelector('.fab');
  function toggle(open) {
    panel.classList.toggle('open', open);
    fab.setAttribute('aria-expanded', String(open));
  }
  fab.addEventListener('click', function () { toggle(!panel.classList.contains('open')); });
  root.querySelector('.x').addEventListener('click', function () { toggle(false); });

  var pct = function (v) { return (v || 0).toFixed(v >= 10 ? 0 : 1) + '%'; };
  var num = function (v) {
    v = v || 0;
    return v >= 1e6 ? (v / 1e6).toFixed(1) + 'M' : v >= 1e3 ? (v / 1e3).toFixed(1) + 'k' : String(Math.round(v));
  };
  function bar(id, v) { $(id).style.width = Math.min(100, Math.max(0, v || 0)) + '%'; }

  function render(d) {
    $('cost').textContent = pct(d.costReductionPct);
    $('fabpct').textContent = '-' + pct(d.costReductionPct);
    $('callsv').textContent = pct(d.llmCallsReductionPct);
    $('latv').textContent = pct(d.latencyReductionPct);
    $('hitv').textContent = pct(d.hitRatePct);
    bar('callsb', d.llmCallsReductionPct); bar('latb', d.latencyReductionPct); bar('hitb', d.hitRatePct);
    var cur = d.currency || '$';
    $('money').textContent = cur + (d.costSaved >= 100 ? d.costSaved.toFixed(0) : (d.costSaved || 0).toFixed(2));
    $('tok').textContent = num(d.tokensSaved);
    $('ms').textContent = d.avgCachedMs || d.avgLlmMs ? Math.round(d.avgCachedMs) + ' vs ' + Math.round(d.avgLlmMs) + ' ms' : '--';
    $('avoid').textContent = num(d.llmCallsAvoided) + ' / ' + num(d.cacheableRequests);
    var su = $('setup');
    if (d.setupTokens > 0) {
      su.style.display = '';
      su.textContent = 'One-time setup (writing example questions): about ' + num(d.setupTokens) + ' tokens, ' + cur + (d.setupCost || 0).toFixed(3) + '. Not included in the percentages above.';
    } else su.style.display = 'none';
    $('ft').textContent = 'Based on ' + num(d.cacheableRequests) + ' requests · updated ' + new Date().toLocaleTimeString();
  }

  function load() {
    fetch(endpoint, { cache: 'no-store' })
      .then(function (r) { if (!r.ok) throw new Error(r.status); return r.json(); })
      .then(render)
      .catch(function () { $('ft').textContent = 'Stats unavailable'; });
  }
  load();
  setInterval(function () { if (!document.hidden) load(); }, refreshMs);
})();
