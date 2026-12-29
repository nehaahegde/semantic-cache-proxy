/*!
 * SemCache website chatbot - embeddable chat bubble that answers only from the site's uploaded data.
 * <script src="https://YOUR-HOST/semcache-chatbot.js" data-site="mysite" data-title="Ask us"></script>
 * Optional: data-color="#2563eb", data-position="left|right", data-greeting="...", data-api="https://YOUR-HOST/"
 */
(function () {
  var tag = document.currentScript;
  var attr = function (n, d) { return (tag && tag.getAttribute(n)) || d; };
  var site = attr('data-site', '');
  if (!site) { console.error('semcache-chatbot: add data-site="your-site-id"'); return; }
  var api = attr('data-api', tag && tag.src ? tag.src.replace(/[^\/]*$/, '') : '/');
  if (api.slice(-1) !== '/') api += '/';
  var endpoint = api + 'kb/ask';
  var title = attr('data-title', 'Chat with us');
  var color = attr('data-color', '#2563eb');
  var side = attr('data-position', 'right') === 'left' ? 'left' : 'right';
  var debug = attr('data-debug', 'false') === 'true';
  var greeting = attr('data-greeting', 'Hi! Ask me anything about this website.');

  var host = document.createElement('div');
  host.style.cssText = 'position:fixed;bottom:20px;' + side + ':20px;z-index:2147483001;';
  document.body.appendChild(host);
  var root = host.attachShadow({ mode: 'open' });

  root.innerHTML = '<style>' +
    ':host{all:initial}*{box-sizing:border-box;font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif}' +
    '.fab{width:56px;height:56px;border:0;border-radius:50%;cursor:pointer;background:' + color + ';color:#fff;font-size:26px;box-shadow:0 4px 14px rgba(0,0,0,.3)}' +
    '.panel{display:none;flex-direction:column;position:absolute;bottom:68px;' + side + ':0;width:350px;max-width:92vw;height:460px;max-height:75vh;' +
    'background:#fff;color:#111827;border-radius:14px;box-shadow:0 10px 40px rgba(0,0,0,.3);overflow:hidden}' +
    '.panel.open{display:flex}' +
    '.hd{background:' + color + ';color:#fff;padding:12px 14px;display:flex;justify-content:space-between;align-items:center;font-weight:600;font-size:15px}' +
    '.x{border:0;background:none;color:#fff;font-size:22px;cursor:pointer}' +
    '.log{flex:1;overflow:auto;padding:12px;background:#f3f4f6}' +
    '.m{margin:6px 0;padding:8px 11px;border-radius:12px;font-size:14px;line-height:1.45;white-space:pre-wrap;word-wrap:break-word;max-width:88%}' +
    '.u{margin-left:auto;background:' + color + ';color:#fff}.b{background:#fff;box-shadow:0 1px 2px rgba(0,0,0,.12)}' +
    '.tag{display:block;margin-top:4px;font-size:11px;color:#059669}' +
    'form{display:flex;gap:6px;padding:10px;border-top:1px solid #e5e7eb;background:#fff}' +
    'input{flex:1;border:1px solid #d1d5db;border-radius:8px;padding:9px;font-size:14px}' +
    'button.s{border:0;border-radius:8px;padding:0 14px;background:' + color + ';color:#fff;font-weight:600;cursor:pointer}button.s:disabled{opacity:.5}' +
    '</style>' +
    '<button class="fab" aria-label="Open chat">&#128172;</button>' +
    '<div class="panel" role="dialog" aria-label="' + title.replace(/"/g, '') + '">' +
    '<div class="hd"><span id="t"></span><button class="x" aria-label="Close">&times;</button></div>' +
    '<div class="log" id="log"></div>' +
    '<form id="f"><input id="q" type="text" placeholder="Type your question..." autocomplete="off" maxlength="500"><button class="s" id="s" type="submit">Send</button></form></div>';

  var $ = function (id) { return root.getElementById(id); };
  var panel = root.querySelector('.panel');
  $('t').textContent = title;

  function add(cls, text, tagText) {
    var m = document.createElement('div'); m.className = 'm ' + cls; m.textContent = text;
    if (tagText) { var t = document.createElement('span'); t.className = 'tag'; t.textContent = tagText; m.appendChild(t); }
    $('log').appendChild(m); $('log').scrollTop = $('log').scrollHeight;
    return m;
  }
  add('b', greeting);

  root.querySelector('.fab').addEventListener('click', function () { panel.classList.toggle('open'); if (panel.classList.contains('open')) $('q').focus(); });
  root.querySelector('.x').addEventListener('click', function () { panel.classList.remove('open'); });

  $('f').addEventListener('submit', function (e) {
    e.preventDefault();
    var q = $('q').value.trim(); if (!q) return;
    $('q').value = ''; $('s').disabled = true;
    add('u', q);
    var wait = add('b', '...');
    fetch(endpoint, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ site: site, question: q }) })
      .then(function (r) { return r.json().then(function (j) { return { ok: r.ok, j: j }; }); })
      .then(function (res) {
        wait.remove();
        if (res.ok) {
          var tagText = res.j.source === 'cache' ? '\u26A1 instant answer' : '';
          if (debug) {
            var j = res.j;
            tagText += (tagText ? '  ' : '') + (j.source === 'cache'
              ? '[' + j.tier + ', similarity ' + j.similarity.toFixed(2) + ']'
              : '[' + j.source + '; closest earlier question ' + j.nearSimilarity.toFixed(2) + ', needs ' + j.lowerThreshold.toFixed(2) + ']');
          }
          add('b', res.j.answer, tagText);
        }
        else add('b', res.j.error || 'Something went wrong. Please try again.');
      })
      .catch(function () { wait.remove(); add('b', 'Could not reach the assistant. Please try again.'); })
      .finally(function () { $('s').disabled = false; $('q').focus(); });
  });
})();
