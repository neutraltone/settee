/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.pairing

import app.opentv.R
import app.opentv.core.ErrorCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * The page a phone or laptop sees when managing channels.
 *
 * Like [PairingPage], one self-contained document with no external requests of any kind — no
 * fonts, no frameworks, no CDN. The browser is talking to a television on the local network, which
 * may have no route to the internet at all, so a page that needed a CDN to render would just fail.
 *
 * Unlike the pairing page this is opened on a phone OR a laptop, so it is responsive and
 * touch-friendly rather than TV-styled. All channel data arrives as JSON and is rendered with
 * `textContent`/DOM APIs (never string-built HTML), so a channel name full of `<`, `"`, `|` or
 * emoji can never break out into markup.
 *
 * Its failures are worded by the app's strings, in its language ([page]'s `text`), as the TV-side
 * pairing page's are; the rest of the page is English.
 */
object ManagerPage {

    /** What the page's script calls each failure it can show, and the string that words it. */
    private val WORDS = linkedMapOf(
        // Fetch rejected: nothing answered, which is also what a closed manager looks like, since
        // its socket goes with it, so this one can't blame the wifi alone. Both it and "closed" send
        // the viewer back to the TV for a new code: each opening has a new token, so reloading this
        // page would only be refused again.
        "unreachable" to R.string.manager_page_unreachable,
        // 403: a token this manager didn't hand out, from a page left open before it was reopened.
        "closed" to R.string.manager_page_closed,
        // Any other status: the TV answered, so the manager is open, but this request failed.
        "notSaved" to R.string.manager_page_not_saved,
        "notLoaded" to R.string.manager_page_not_loaded,
        "notTested" to R.string.manager_page_not_tested,
        "nasRequired" to R.string.manager_page_nas_required,
        "urlRequired" to R.string.manager_page_url_required,
        "loginRequired" to R.string.manager_page_login_required,
        "macRequired" to R.string.manager_page_mac_required,
        // Only when the TV's answer leaves its own sentence out, which it doesn't today.
        "nasFailed" to R.string.recset_status_failed,
        "testFailed" to R.string.error_test_failed,
    )

    /** Every sentence the page can show for a failure; docs/ERRORS.md lists each. */
    val SENTENCES: List<Int> get() = WORDS.values.toList()

    /** [WORDS] as a script literal. `</` is escaped so no translation can close the script early. */
    private fun words(text: (Int) -> String): String =
        Json.encodeToString(buildJsonObject { WORDS.forEach { (name, id) -> put(name, JsonPrimitive(text(id))) } })
            .replace("</", "<\\/")

    /** Each failure's [ErrorCode], by its name in [WORDS]. */
    private fun codes(): String = Json.encodeToString(
        buildJsonObject { WORDS.forEach { (name, id) -> put(name, JsonPrimitive(ErrorCode.of(id)?.name)) } },
    )

    fun page(token: String, text: (Int) -> String): String = """
        <!DOCTYPE html>
        <html lang="en">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
        <meta name="robots" content="noindex, nofollow">
        <title>OpenTV: manage channels</title>
        <style>
          :root { --bg:#07080c; --surface:#12141d; --surface2:#181b26; --line:#2a2f3d;
                  --text:#e8eaf0; --muted:#a8aec0; --accent:#7c93ff; --accent2:#3a447a;
                  --gold:#ffd166; --err:#ff6b6b; --ok:#6ee7a0; }
          * { box-sizing:border-box; -webkit-tap-highlight-color:transparent; }
          body { margin:0; background:var(--bg); color:var(--text);
                 font:16px/1.5 -apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif; }
          .wrap { max-width:760px; margin:0 auto; padding:20px 16px 80px; }
          header { position:sticky; top:0; z-index:5; background:linear-gradient(var(--bg),var(--bg) 78%,rgba(7,8,12,0));
                   padding-top:8px; }
          h1 { font-size:1.35rem; margin:0; letter-spacing:-.02em; }
          .hint { color:var(--muted); font-size:.85rem; margin:4px 0 14px; }
          .search { width:100%; padding:13px 14px; font-size:17px; margin-bottom:14px;
                    background:var(--surface); color:var(--text); border:1px solid var(--line); border-radius:11px; }
          .search:focus { outline:none; border-color:var(--accent); }
          .chips { display:flex; flex-wrap:wrap; gap:8px; margin-bottom:14px; }
          .chip { padding:9px 14px; font-size:.9rem; border-radius:999px; cursor:pointer;
                  background:var(--surface); border:1px solid var(--line); color:var(--muted); }
          .chip.on { background:var(--accent2); border-color:var(--accent); color:var(--text); }
          .list { display:flex; flex-direction:column; gap:8px; }
          .cat { display:flex; align-items:center; gap:12px; padding:15px 16px; cursor:pointer;
                 background:var(--surface); border:1px solid var(--line); border-radius:12px; }
          .cat:active { background:var(--surface2); }
          .cat .label { flex:1; font-weight:600; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
          .cat .count { color:var(--muted); font-size:.85rem; font-variant-numeric:tabular-nums; }
          .cat .chev { color:var(--muted); }
          .row { display:flex; align-items:center; gap:11px; padding:10px 12px;
                 background:var(--surface); border:1px solid var(--line); border-radius:12px; }
          .row.hidden { opacity:.55; }
          .logo { width:44px; height:44px; border-radius:8px; background:#000; object-fit:contain; flex:none; }
          .rowmeta { flex:1; min-width:0; }
          .name { font-weight:600; cursor:text; display:inline-block; max-width:100%;
                  overflow:hidden; text-overflow:ellipsis; white-space:nowrap; vertical-align:bottom; }
          .name:hover { text-decoration:underline dotted; }
          .rename { width:100%; padding:6px 8px; font-size:16px; font-weight:600;
                    background:var(--bg); color:var(--text); border:1px solid var(--accent); border-radius:8px; }
          .sub { color:var(--muted); font-size:.78rem; margin-top:2px; }
          .sub .badge { color:var(--err); font-weight:600; }
          .ctrls { display:flex; align-items:center; gap:6px; flex:none; }
          .btn { width:40px; height:40px; display:flex; align-items:center; justify-content:center;
                 font-size:18px; border-radius:9px; cursor:pointer; user-select:none;
                 background:var(--surface2); border:1px solid var(--line); color:var(--muted); }
          .btn:active { transform:scale(.92); }
          .btn.star.on { color:var(--gold); border-color:var(--gold); }
          .btn.eye.on { color:var(--accent); border-color:var(--accent); }
          .btn.mv { font-size:14px; }
          .btn[disabled] { opacity:.3; pointer-events:none; }
          .back { display:inline-flex; align-items:center; gap:6px; padding:9px 14px; margin-bottom:12px;
                  background:var(--surface); border:1px solid var(--line); border-radius:10px;
                  color:var(--text); font-weight:600; cursor:pointer; }
          .chanhead { font-size:1.1rem; font-weight:700; margin:0 0 4px; }
          .empty { color:var(--muted); text-align:center; padding:40px 10px; }
          #status { position:fixed; left:50%; bottom:18px; transform:translateX(-50%) translateY(120%);
                    max-width:90%; padding:11px 18px; border-radius:11px; font-size:.9rem; font-weight:600;
                    background:var(--surface2); border:1px solid var(--line); color:var(--text);
                    transition:transform .25s ease; z-index:20; box-shadow:0 8px 24px rgba(0,0,0,.4); }
          #status.show { transform:translateX(-50%) translateY(0); }
          #status .detail, .empty .detail { display:block; margin-top:4px; font-size:.85em; opacity:.75; }
          #status.ok { border-color:var(--ok); color:var(--ok); }
          #status.err { border-color:var(--err); color:#ffc9c9; }
          .privacy { color:var(--muted); font-size:.8rem; margin-top:28px; line-height:1.5; }
          details.rec { background:var(--surface); border:1px solid var(--line); border-radius:12px; margin-bottom:16px; }
          details.rec summary { padding:14px 16px; font-weight:600; cursor:pointer; list-style:none; }
          details.rec summary::-webkit-details-marker { display:none; }
          details.rec summary::before { content:'\25B8'; color:var(--muted); margin-right:8px; }
          details.rec[open] summary::before { content:'\25BE'; }
          details.rec .body { padding:0 16px 16px; }
          .field { display:block; margin:10px 0; }
          .field span { display:block; color:var(--muted); font-size:.8rem; margin-bottom:4px; }
          .field input { width:100%; padding:11px 12px; font-size:16px; background:var(--bg); color:var(--text);
                         border:1px solid var(--line); border-radius:9px; }
          .field input:focus { outline:none; border-color:var(--accent); }
          .save { margin-top:6px; padding:12px 18px; font-size:15px; font-weight:600;
                  background:var(--accent2); color:var(--text); border:1px solid var(--accent); border-radius:10px; cursor:pointer; }
          .save:active { transform:scale(.97); }
          .save[disabled] { opacity:.5; pointer-events:none; }
          .field select { width:100%; padding:11px 12px; font-size:16px; background:var(--bg); color:var(--text);
                          border:1px solid var(--line); border-radius:9px; }
          .field select:focus { outline:none; border-color:var(--accent); }
          /* `.field { display:block }` above would otherwise override the [hidden] attribute, leaving
             a type's irrelevant fields (e.g. username/password on a Stalker portal) on screen. */
          .field[hidden] { display:none; }
        </style>
        </head>
        <body>
          <div class="wrap">
            <header>
              <h1>OpenTV: manage channels</h1>
              <p class="hint">Changes apply to your TV the moment you make them.</p>
            </header>

            <details class="rec" id="provCard">
              <summary>Add a provider</summary>
              <div class="body">
                <p class="hint">Add an Xtream, M3U or Stalker portal from here. A real keyboard beats the TV remote. Your login stays on the TV.</p>
                <label class="field"><span>Type</span>
                  <select id="provKind">
                    <option value="xtream">Xtream Codes login</option>
                    <option value="m3u">M3U playlist URL</option>
                    <option value="stalker">Stalker portal</option>
                  </select></label>
                <label class="field"><span>Name (optional)</span>
                  <input id="provName" placeholder="My provider" autocapitalize="off" autocorrect="off" spellcheck="false"></label>
                <label class="field"><span id="provUrlLabel">Server address</span>
                  <input id="provUrl" placeholder="http://example.com:8080" autocapitalize="off" autocorrect="off" spellcheck="false"></label>
                <label class="field" id="provUserField"><span>Username</span>
                  <input id="provUser" autocapitalize="off" autocorrect="off" spellcheck="false"></label>
                <label class="field" id="provPassField"><span>Password</span>
                  <input id="provPass" type="password" autocomplete="off"></label>
                <label class="field" id="provMacField"><span>MAC address</span>
                  <input id="provMac" placeholder="00:1A:79:xx:xx:xx" autocapitalize="off" autocorrect="off" spellcheck="false"></label>
                <button class="save" id="provSave">Add &amp; load channels</button>
                <button class="save" id="provTest" style="background:var(--surface2);border-color:var(--line);margin-left:8px;">Test</button>
              </div>
            </details>

            <details class="rec" id="recCard">
              <summary>Recording to NAS (SMB)</summary>
              <div class="body">
                <p class="hint">Point recordings at a network drive. It's saved straight to your TV, and the password stays there.</p>
                <label class="field"><span>Server (IP address)</span>
                  <input id="recHost" placeholder="192.168.0.214" autocapitalize="off" autocorrect="off" spellcheck="false"></label>
                <label class="field"><span>Share</span>
                  <input id="recShare" placeholder="Settee" autocapitalize="off" autocorrect="off" spellcheck="false"></label>
                <label class="field"><span>Folder (optional)</span>
                  <input id="recFolder" placeholder="(leave blank)" autocapitalize="off" autocorrect="off" spellcheck="false"></label>
                <label class="field"><span>Username</span>
                  <input id="recUser" placeholder="record" autocapitalize="off" autocorrect="off" spellcheck="false"></label>
                <label class="field"><span>Password</span>
                  <input id="recPass" type="password" autocomplete="off"></label>
                <button class="save" id="recSave">Save &amp; use NAS</button>
                <button class="save" id="recTest" style="background:var(--surface2);border-color:var(--line);margin-left:8px;">Test connection</button>
              </div>
            </details>

            <section id="catView">
              <div id="srcBar" class="chips" hidden></div>
              <input id="catSearch" class="search" type="text" placeholder="Filter categories…"
                     autocapitalize="off" autocorrect="off" spellcheck="false">
              <div id="catList" class="list"></div>
              <div id="catEmpty" class="empty" hidden></div>
            </section>

            <section id="chanView" hidden>
              <div id="back" class="back">&#8249;&nbsp;Categories</div>
              <h2 id="chanHead" class="chanhead"></h2>
              <p class="hint" id="chanHint">Tap a name to rename. Star to favourite, eye to hide, arrows to reorder.</p>
              <div id="chanList" class="list"></div>
              <div id="chanEmpty" class="empty" hidden></div>
            </section>

            <p class="privacy">
              This page is served by your television, over your own network. There is no OpenTV
              account and no OpenTV server. Nothing you change here leaves your home.
            </p>
          </div>

          <div id="status"></div>

        <script>
          var EMBEDDED_TOKEN = "$token";
          var S = ${words(text)};
          var C = ${codes()};
          var token = new URLSearchParams(location.search).get('t') || EMBEDDED_TOKEN;

          var meta = { sources: [], categories: [] };
          var currentSource = null;   // selected source filter, null = all
          var currentCat = null;      // the category object being viewed
          var channels = [];          // rows currently shown, in display order

          var el = function(id){ return document.getElementById(id); };
          var statusTimer = null;
          // An error's detail line (code · kind · status) goes quietly under its sentence, as in the app.
          function setStatus(msg, kind, detail){
            var s = el('status');
            s.textContent = msg;
            if (detail){
              var d = document.createElement('span');
              d.className = 'detail';
              d.textContent = detail;
              s.appendChild(d);
            }
            s.className = 'show ' + (kind || '');
            if (statusTimer) clearTimeout(statusTimer);
            statusTimer = setTimeout(function(){ s.className = kind || ''; }, 2600);
          }

          function withToken(path){ return path + (path.indexOf('?') >= 0 ? '&' : '?') + 't=' + encodeURIComponent(token); }
          // Rejects with { status } when the TV answered but not with OK, or {} when nothing answered,
          // so a failure says which it was rather than always blaming the wifi.
          async function request(path, init){
            var r;
            try { r = await fetch(withToken(path), init); } catch (e) { throw {}; }
            if (!r.ok) throw { status: r.status };
            try { return await r.json(); } catch (e) { throw { status: r.status }; }
          }
          function getJson(path){ return request(path); }
          function post(path, bodyObj){
            return request(path, {
              method: 'POST', headers: { 'Content-Type': 'application/json' },
              body: JSON.stringify(bodyObj)
            });
          }
          // Which of S's failures a failed request is: answered is what to say once the TV has answered with
          // anything but a refused token ('notSaved', 'notLoaded' or 'notTested').
          function failureOf(e, answered){
            var status = e && e.status;
            if (!status) return 'unreachable';
            if (status === 403) return 'closed';
            return answered;
          }
          // One of S's failures, by name, with its code first on the detail line.
          function say(name, rest){ setStatus(S[name], 'err', C[name] + (rest ? ' · ' + rest : '')); }
          function showFailure(e, answered){ say(failureOf(e, answered), e && e.status ? 'HTTP ' + e.status : null); }
          function showSaveFailure(e){ showFailure(e, 'notSaved'); }
          function showTestFailure(e){ showFailure(e, 'notTested'); }
          // In place of a list that didn't load.
          function showNotLoaded(box, e){
            var name = failureOf(e, 'notLoaded');
            box.hidden = false; box.textContent = S[name];
            var d = document.createElement('span');
            d.className = 'detail';
            d.textContent = C[name] + (e && e.status ? ' · HTTP ' + e.status : '');
            box.appendChild(d);
          }
          // What the TV said about a failed test or add, or S's own words when it said nothing.
          function showAnswer(r, name){
            if (r && r.error) setStatus(r.error, 'err', r.detail); else say(name);
          }

          // ---- Categories --------------------------------------------------------------------
          async function loadMeta(){
            try {
              meta = await getJson('/meta');
              renderSources();
              renderCategories();
            } catch (e) {
              el('catList').innerHTML = '';
              showNotLoaded(el('catEmpty'), e);
            }
          }

          function renderSources(){
            var bar = el('srcBar');
            if (!meta.sources || meta.sources.length < 2) { bar.hidden = true; return; }
            bar.hidden = false;
            bar.innerHTML = '';
            var mk = function(label, id){
              var c = document.createElement('div');
              c.className = 'chip' + (currentSource === id ? ' on' : '');
              c.textContent = label;
              c.onclick = function(){ currentSource = id; renderSources(); renderCategories(); };
              bar.appendChild(c);
            };
            mk('All sources', null);
            meta.sources.forEach(function(s){ mk(s.name, s.id); });
          }

          function renderCategories(){
            var q = el('catSearch').value.trim().toLowerCase();
            var list = el('catList');
            list.innerHTML = '';
            var cats = (meta.categories || []).filter(function(c){
              if (currentSource !== null && c.sourceId !== currentSource) return false;
              if (q && c.label.toLowerCase().indexOf(q) < 0) return false;
              return true;
            });
            var empty = el('catEmpty');
            if (cats.length === 0) {
              empty.hidden = false;
              empty.textContent = (meta.categories && meta.categories.length) ? 'No categories match that.' : 'No channels yet. Add a provider above to get started.';
              return;
            }
            empty.hidden = true;
            cats.forEach(function(c){
              var row = document.createElement('div');
              row.className = 'cat';
              var label = document.createElement('span'); label.className = 'label'; label.textContent = c.label;
              var count = document.createElement('span'); count.className = 'count'; count.textContent = c.count;
              var chev = document.createElement('span'); chev.className = 'chev'; chev.innerHTML = '&#8250;';
              row.appendChild(label); row.appendChild(count); row.appendChild(chev);
              row.onclick = function(){ openCategory(c); };
              list.appendChild(row);
            });
          }
          el('catSearch').addEventListener('input', renderCategories);

          // ---- Channels ----------------------------------------------------------------------
          async function openCategory(cat){
            currentCat = cat;
            el('catView').hidden = true;
            el('chanView').hidden = false;
            el('chanHead').textContent = cat.label;
            window.scrollTo(0, 0);
            var listEl = el('chanList'); listEl.innerHTML = '';
            var empty = el('chanEmpty'); empty.hidden = true;
            try {
              channels = await getJson('/channels?cat=' + encodeURIComponent(cat.id) + '&source=' + cat.sourceId);
              renderChannels();
            } catch (e) {
              showNotLoaded(empty, e);
            }
          }

          el('back').onclick = function(){
            el('chanView').hidden = true;
            el('catView').hidden = false;
            channels = [];
          };

          function renderChannels(){
            var listEl = el('chanList');
            listEl.innerHTML = '';
            var empty = el('chanEmpty');
            if (!channels.length) { empty.hidden = false; empty.textContent = 'No channels in this category.'; return; }
            empty.hidden = true;
            channels.forEach(function(c, i){ listEl.appendChild(buildRow(c, i)); });
          }

          function buildRow(c, index){
            var row = document.createElement('div');
            row.className = 'row' + (c.hidden ? ' hidden' : '');

            var logo = document.createElement('img');
            logo.className = 'logo'; logo.alt = '';
            if (c.logo) { logo.src = c.logo; } else { logo.style.visibility = 'hidden'; }
            logo.onerror = function(){ logo.style.visibility = 'hidden'; };

            var mid = document.createElement('div'); mid.className = 'rowmeta';
            var name = document.createElement('span'); name.className = 'name'; name.textContent = c.name;
            name.onclick = function(){ startRename(name, c); };
            var sub = document.createElement('div'); sub.className = 'sub';
            mid.appendChild(name); mid.appendChild(sub);
            function refreshSub(){
              sub.innerHTML = '';
              if (c.number !== null && c.number !== undefined) {
                sub.appendChild(document.createTextNode('No. ' + c.number));
              }
              if (c.hidden) {
                if (sub.childNodes.length) sub.appendChild(document.createTextNode('  ·  '));
                var b = document.createElement('span'); b.className = 'badge'; b.textContent = 'Hidden';
                sub.appendChild(b);
              }
              if (!sub.childNodes.length) sub.textContent = c.original !== c.name ? c.original : ' ';
            }
            refreshSub();

            var ctrls = document.createElement('div'); ctrls.className = 'ctrls';

            var star = document.createElement('div');
            star.className = 'btn star' + (c.favourite ? ' on' : '');
            star.innerHTML = c.favourite ? '&#9733;' : '&#9734;';
            star.title = 'Favourite';
            star.onclick = function(){
              var target = !c.favourite;
              post('/channel', { id: c.id, favourite: target })
                .then(function(){ c.favourite = target; star.className = 'btn star' + (target ? ' on' : ''); star.innerHTML = target ? '&#9733;' : '&#9734;'; setStatus(target ? 'Favourited' : 'Unfavourited', 'ok'); })
                .catch(showSaveFailure);
            };

            var eye = document.createElement('div');
            eye.className = 'btn eye' + (c.hidden ? '' : ' on');
            eye.innerHTML = c.hidden ? '&#128584;' : '&#128065;';
            eye.title = c.hidden ? 'Hidden. Tap to show' : 'Showing. Tap to hide';
            eye.onclick = function(){
              var target = !c.hidden;
              post('/channel', { id: c.id, hidden: target })
                .then(function(){
                  c.hidden = target;
                  row.className = 'row' + (target ? ' hidden' : '');
                  eye.className = 'btn eye' + (target ? '' : ' on');
                  eye.innerHTML = target ? '&#128584;' : '&#128065;';
                  eye.title = target ? 'Hidden. Tap to show' : 'Showing. Tap to hide';
                  refreshSub();
                  setStatus(target ? 'Hidden from the guide' : 'Showing in the guide', 'ok');
                })
                .catch(showSaveFailure);
            };

            var up = document.createElement('div');
            up.className = 'btn mv'; up.innerHTML = '&#9650;'; up.title = 'Move up';
            if (index === 0) up.setAttribute('disabled', '');
            up.onclick = function(){ move(index, index - 1); };

            var down = document.createElement('div');
            down.className = 'btn mv'; down.innerHTML = '&#9660;'; down.title = 'Move down';
            if (index === channels.length - 1) down.setAttribute('disabled', '');
            down.onclick = function(){ move(index, index + 1); };

            ctrls.appendChild(star); ctrls.appendChild(eye); ctrls.appendChild(up); ctrls.appendChild(down);
            row.appendChild(logo); row.appendChild(mid); row.appendChild(ctrls);
            return row;
          }

          function startRename(span, c){
            var input = document.createElement('input');
            input.type = 'text'; input.className = 'rename'; input.value = c.name;
            span.replaceWith(input); input.focus(); input.select();
            var closed = false;
            function finish(save){
              if (closed) return; closed = true;
              var val = input.value.trim();
              if (save) {
                c.name = val || c.original;
                post('/channel', { id: c.id, name: val })
                  .then(function(){ setStatus('Renamed', 'ok'); })
                  .catch(showSaveFailure);
              }
              var fresh = document.createElement('span');
              fresh.className = 'name'; fresh.textContent = c.name;
              fresh.onclick = function(){ startRename(fresh, c); };
              input.replaceWith(fresh);
            }
            input.addEventListener('keydown', function(e){
              if (e.key === 'Enter') { e.preventDefault(); finish(true); }
              else if (e.key === 'Escape') { finish(false); }
            });
            input.addEventListener('blur', function(){ finish(true); });
          }

          function move(from, to){
            if (to < 0 || to >= channels.length) return;
            var item = channels.splice(from, 1)[0];
            channels.splice(to, 0, item);
            renderChannels();
            saveOrder(channels.map(function(c){ return c.id; }));
          }

          // Quick taps would each post the category's whole order. Instead one save is in flight at
          // a time, and taps meanwhile only replace the order waiting to go next, per category, so
          // the order on screen is the one saved even if an earlier save was slow or failed.
          var waitingOrders = [];   // { cat, ids }, oldest first
          var savingOrder = false;
          var unsavedCats = [];     // categories whose last save failed, until they're saved again
          var lastOrderFailure = null;
          function saveOrder(ids){
            unsavedCats = unsavedCats.filter(function(c){ return c !== currentCat; });
            var last = waitingOrders[waitingOrders.length - 1];
            if (last && last.cat === currentCat) last.ids = ids;
            else waitingOrders.push({ cat: currentCat, ids: ids });
            if (!savingOrder) sendNextOrder();
          }
          function sendNextOrder(){
            var next = waitingOrders.shift();
            if (!next) { savingOrder = false; return; }
            savingOrder = true;
            post('/reorder', { ids: next.ids })
              // Another category's failed save keeps its error showing rather than 'Order saved'.
              .then(function(){
                if (waitingOrders.length) return;
                if (unsavedCats.length) showSaveFailure(lastOrderFailure);
                else setStatus('Order saved', 'ok');
              })
              // A newer order for the same category replaces this one; for another, it doesn't.
              .catch(function(e){
                if (waitingOrders.some(function(o){ return o.cat === next.cat; })) return;
                unsavedCats.push(next.cat);
                lastOrderFailure = e;
                showSaveFailure(e);
              })
              .then(sendNextOrder);
          }

          // ---- Recording / NAS settings ------------------------------------------------------
          async function loadRecording(){
            try {
              var r = await getJson('/recording');
              el('recHost').value = r.host || '';
              el('recShare').value = r.share || '';
              el('recFolder').value = r.folder || '';
              el('recUser').value = r.user || '';
              el('recPass').placeholder = r.hasPassword ? '•••• (unchanged)' : '';
              if (r.target === 'SMB') el('recCard').open = true;
            } catch (e) { /* leave the form blank if the TV can't be reached yet */ }
          }
          function smbBody(){
            return {
              host: el('recHost').value.trim(),
              share: el('recShare').value.trim(),
              folder: el('recFolder').value.trim(),
              user: el('recUser').value.trim(),
              password: el('recPass').value
            };
          }
          function showTest(r){
            if (r && r.ok) setStatus('Connected to the NAS. Recordings will save there. ✓', 'ok');
            else showAnswer(r, 'nasFailed');
          }
          el('recSave').onclick = function(){
            var body = smbBody();
            if (!body.host || !body.share) { say('nasRequired'); return; }
            setStatus('Saving & testing…');
            post('/recording', body)
              .then(function(){
                el('recPass').value = '';
                el('recPass').placeholder = '•••• (unchanged)';
                return post('/recording/test', {});   // test the settings we just stored
              })
              .then(showTest)
              .catch(showSaveFailure);
          };
          el('recTest').onclick = function(){
            setStatus('Testing…');
            post('/recording/test', smbBody())
              .then(showTest)
              .catch(showTestFailure);
          };

          // ---- Add a provider ----------------------------------------------------------------
          function provType(){ return el('provKind').value; }
          function syncProvFields(){
            var k = provType();
            el('provUserField').hidden = (k !== 'xtream');
            el('provPassField').hidden = (k !== 'xtream');
            el('provMacField').hidden = (k !== 'stalker');
            el('provUrlLabel').textContent = (k === 'm3u') ? 'Playlist URL' : (k === 'stalker' ? 'Portal URL' : 'Server address');
            el('provUrl').placeholder = (k === 'm3u') ? 'http://example.com/playlist.m3u'
              : (k === 'stalker' ? 'http://portal.example.com:80/c' : 'http://example.com:8080');
          }
          el('provKind').addEventListener('change', syncProvFields);
          syncProvFields();

          function provBody(){
            return { kind: provType(), name: el('provName').value.trim(), url: el('provUrl').value.trim(),
                     username: el('provUser').value.trim(), password: el('provPass').value, mac: el('provMac').value.trim() };
          }
          function provInvalid(b){
            if (!b.url) return 'urlRequired';
            if (b.kind === 'xtream' && (!b.username || !b.password)) return 'loginRequired';
            if (b.kind === 'stalker' && !b.mac) return 'macRequired';
            return null;
          }
          el('provTest').onclick = function(){
            var b = provBody(); var bad = provInvalid(b); if (bad){ say(bad); return; }
            setStatus('Testing…');
            post('/source/test', b)
              .then(function(r){ if (r && r.ok) setStatus(r.message || 'Looks good.', 'ok'); else showAnswer(r, 'testFailed'); })
              .catch(showTestFailure);
          };
          el('provSave').onclick = function(){
            var b = provBody(); var bad = provInvalid(b); if (bad){ say(bad); return; }
            // One request at a time: a second tap queues behind the first, and stores a second copy if it worked.
            var save = el('provSave'); save.disabled = true;
            setStatus('Adding & loading channels…');
            post('/source', b)
              .then(function(r){
                save.disabled = false;
                if (r && r.ok){
                  setStatus('Added. ' + (r.channels || 0) + ' channels loaded.', 'ok');
                  el('provUrl').value = ''; el('provUser').value = ''; el('provPass').value = '';
                  el('provMac').value = ''; el('provName').value = '';
                  loadMeta();
                } else showAnswer(r, 'notSaved');
              })
              .catch(function(e){ save.disabled = false; showSaveFailure(e); });
          };

          loadMeta();
          loadRecording();
        </script>
        </body>
        </html>
    """.trimIndent()
}
