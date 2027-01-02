package com.tapprentice.web

/** What runs inside a page, to read it and to press things. It only answers questions and never gives the page a way to reach the app. */
internal object PageScript {
    /** Before the page's own code: remembers what listens for presses, because nothing in a page shows that afterwards. */
    val AT_START = """
(function(){ if (window.__tpHears) return;
  window.__tpHears = new WeakSet(); window.__tpChanged = 0;
  var add = EventTarget.prototype.addEventListener;
  EventTarget.prototype.addEventListener = function(type){
    if (this instanceof Element && /^(click|mousedown|mouseup|pointerdown|pointerup|touchstart|touchend)$/.test(type)) window.__tpHears.add(this);
    return add.apply(this, arguments);
  };
  new MutationObserver(function(){ window.__tpChanged = performance.now(); }).observe(document, {childList:true, subtree:true, attributes:true, characterData:true});
})();""".trim()

    /** Loading, or how long ago the page last changed, in milliseconds. */
    const val QUIET = "document.readyState !== 'complete' ? 'loading' : String(Math.round(performance.now() - (window.__tpChanged || 0)))"

    val LOOK = """
(function(){
  var W = innerWidth, H = innerHeight, out = [], refs = [];
  function tidy(s){ return (s || '').replace(/\s+/g, ' ').trim(); }
  function style(e){ return getComputedStyle(e); }
  function shown(e, r){
    if (r.width < 2 || r.height < 2 || r.bottom <= 0 || r.right <= 0 || r.top >= H || r.left >= W) return false;
    var s = style(e); return s.visibility !== 'hidden' && s.display !== 'none' && +s.opacity > 0.05;
  }
  function covered(e, r){
    var x = Math.min(Math.max((Math.max(r.left,0) + Math.min(r.right,W)) / 2, 1), W - 1), y = Math.min(Math.max((Math.max(r.top,0) + Math.min(r.bottom,H)) / 2, 1), H - 1);
    var hit = document.elementFromPoint(x, y);
    return !!hit && hit !== e && !e.contains(hit) && !hit.contains(e) && !(hit.getRootNode() !== document);
  }
  var ROLES = /^(button|link|checkbox|radio|switch|tab|menuitem|menuitemradio|menuitemcheckbox|option|combobox|textbox|searchbox|slider|gridcell)$/;
  function presses(e){
    var t = e.tagName;
    if (/^(BUTTON|INPUT|SELECT|TEXTAREA|SUMMARY)$/.test(t) || (t === 'A' && e.hasAttribute('href'))) return true;
    if (t === 'BODY' || t === 'HTML') return false;
    if (e.isContentEditable && !(e.parentElement && e.parentElement.isContentEditable)) return true;
    if (ROLES.test(e.getAttribute('role') || '') || e.hasAttribute('onclick') || (window.__tpHears && window.__tpHears.has(e))) return true;
    if (e.hasAttribute('tabindex') && e.tabIndex >= 0) return true;
    return style(e).cursor === 'pointer' && !(e.parentElement && style(e.parentElement).cursor === 'pointer');
  }
  function named(e){
    var by = e.getAttribute('aria-labelledby');
    if (by) { var s = by.split(/\s+/).map(function(i){ var n = document.getElementById(i); return n ? n.textContent : ''; }).join(' '); if (tidy(s)) return tidy(s); }
    var a = tidy(e.getAttribute('aria-label')); if (a) return a;
    if (e.labels && e.labels.length) { var l = tidy(e.labels[0].innerText); if (l) return l; }
    return '';
  }
  function words(e){ return tidy(((e.getAttribute('class') || '') + ' ' + (e.id || '')).replace(/[-_]+/g, ' ')); }
  /* A square of a board says nothing in words, so its place and what is drawn in it are put into words. */
  function described(e){
    var p = e.parentElement, kind = (e.classList && e.classList[0]) || '', place = '';
    var same = p ? Array.prototype.filter.call(p.querySelectorAll(e.tagName), function(x){ return kind && x.classList[0] === kind; }) : [];
    if (same.length < 4 && p && p.parentElement) same = Array.prototype.filter.call(p.parentElement.querySelectorAll(e.tagName), function(x){ return kind && x.classList[0] === kind; });
    if (same.length >= 4) {
      var tops = [], lefts = [];
      same.forEach(function(x){ var r = x.getBoundingClientRect();
        if (!tops.some(function(t){ return Math.abs(t - r.top) < r.height / 2; })) tops.push(r.top);
        if (!lefts.some(function(t){ return Math.abs(t - r.left) < r.width / 2; })) lefts.push(r.left); });
      tops.sort(function(a,b){return a-b}); lefts.sort(function(a,b){return a-b});
      var me = e.getBoundingClientRect(), row = tops.findIndex(function(t){ return Math.abs(t - me.top) < me.height / 2; }) + 1, col = lefts.findIndex(function(t){ return Math.abs(t - me.left) < me.width / 2; }) + 1;
      if (tops.length > 1 && lefts.length > 1) {
        var inside = tidy(Array.prototype.map.call(e.querySelectorAll('*'), function(x){ return tidy(x.getAttribute('aria-label') || x.getAttribute('alt') || words(x)); }).join(' ')) || tidy(Array.prototype.slice.call(e.classList, 1).filter(function(c){ return /^(x|o|cross|circle|nought|black|white|red|blue|player.*|taken|filled)$/i.test(c); }).join(' '));
        place = kind.replace(/[-_]+/g, ' ') + ' in row ' + row + ', column ' + col + (inside ? ', marked ' + inside.slice(0, 40) : ', empty');
      }
    }
    return place || words(e).slice(0, 60);
  }
  function push(e, r, kind, label, more){
    var x = Math.max(r.left, 0), y = Math.max(r.top, 0);
    var o = {i: refs.length, k: kind, l: label.slice(0, 400), d: e.id || e.getAttribute('name') || '', x: Math.round(x), y: Math.round(y), r: Math.round(Math.min(r.right, W)), b: Math.round(Math.min(r.bottom, H))};
    for (var m in more || {}) o[m] = more[m];
    refs.push(e); out.push(o);
  }
  function control(e, r){
    var t = e.tagName, type = (e.type || '').toLowerCase(), role = e.getAttribute('role') || '', off = {off: !!e.disabled || e.getAttribute('aria-disabled') === 'true', f: document.activeElement === e};
    var label = named(e);
    if (t === 'INPUT' && type === 'hidden') return;
    if (t === 'SELECT') { off.v = e.selectedIndex >= 0 ? tidy(e.options[e.selectedIndex].text) : ''; push(e, r, 'select', (label || words(e) || 'List') + ' (choose: ' + Array.prototype.slice.call(e.options, 0, 12).map(function(o){ return tidy(o.text); }).join(', ') + ')', off); return; }
    if (t === 'TEXTAREA' || (t === 'INPUT' && !/^(button|submit|reset|image|checkbox|radio|file|range|color)$/.test(type)) || e.isContentEditable || role === 'textbox' || role === 'searchbox') {
      off.v = type === 'password' ? '' : (e.value !== undefined ? e.value : e.innerText); off.p = type === 'password';
      push(e, r, 'field', (label || tidy(e.placeholder) || tidy(e.title) || words(e) || 'Text') + (type === 'search' && !/search/i.test(label) ? ' search' : ''), off); return;
    }
    if (t === 'INPUT' && type === 'file') { off.off = true; push(e, r, 'button', (label || 'Choose a file') + ' (file)', off); return; }
    if (type === 'checkbox' || type === 'radio' || /^(checkbox|radio|switch|menuitemradio|menuitemcheckbox)$/.test(role)) {
      off.c = e.checked === true || e.getAttribute('aria-checked') === 'true';
      push(e, r, type === 'radio' || /radio/.test(role) ? 'radio' : role === 'switch' ? 'switch' : 'checkbox', label || tidy(e.innerText) || tidy(e.value) || words(e), off); return;
    }
    label = label || (t === 'INPUT' ? tidy(e.value) : tidy(e.innerText)) || tidy(e.title);
    if (!label) { var pic = e.querySelector && e.querySelector('img[alt],svg[aria-label],[aria-label],title'); if (pic) label = tidy(pic.getAttribute('alt') || pic.getAttribute('aria-label') || pic.textContent); }
    push(e, r, t === 'BUTTON' || t === 'INPUT' || role === 'button' ? 'button' : 'item', label || described(e), off);
  }
  function walk(e, deep){
    if (deep > 60 || out.length > 220 || e.id === '__tpRing' || /^(SCRIPT|STYLE|NOSCRIPT|TEMPLATE|HEAD|SVG)$/i.test(e.tagName)) return;
    var r = e.getBoundingClientRect();
    if (e.tagName === 'IFRAME') {
      if (/recaptcha|hcaptcha|turnstile|challenges\.cloudflare/.test(e.src) && shown(e, r) && r.height > 40) push(e, r, 'button', 'Captcha: prove you are a person', {});
      return;
    }
    if (e !== document.body) {
      if (style(e).display === 'none') return;
      if (presses(e) && shown(e, r)) {
        var inner = e.querySelector('a[href],button,input,select,textarea,[role=button]');
        if (!covered(e, r) && !(inner && tidy(e.innerText).length > 160)) control(e, r);
        if (!inner) return;
      } else if (shown(e, r)) {
        var own = ''; for (var n = e.firstChild; n; n = n.nextSibling) if (n.nodeType === 3) own += n.nodeValue + ' ';
        if (tidy(own)) {
          var busy = e.querySelector('a[href],button,input,select,textarea,[role=button],[onclick],[tabindex]');
          if (!busy) { push(e, r, 'text', tidy(e.innerText), {}); return; }
          push(e, r, 'text', tidy(own), {});
        } else if (e.tagName === 'IMG' && tidy(e.alt)) { push(e, r, 'text', 'Picture: ' + tidy(e.alt), {}); return; }
      }
    }
    var kids = e.shadowRoot ? e.shadowRoot.children : e.children;
    for (var i = 0; i < kids.length; i++) walk(kids[i], deep + 1);
  }
  if (document.body) walk(document.body, 0);
  window.__tpRefs = refs;
  var root = document.scrollingElement || document.documentElement;
  return JSON.stringify({url: location.href, title: document.title || '', w: W, h: H, up: root.scrollTop > 4, down: root.scrollTop + H < root.scrollHeight - 4, items: out});
})()""".trim()

    /** Where to press, in the pixels of the view, after bringing it into sight. Empty when it is gone. Shows a ring there. */
    fun aim(ref: Int) = """
(function(){ var e = (window.__tpRefs || [])[$ref]; if (!e || !e.isConnected) return '';
  var r = e.getBoundingClientRect(); if (r.top < 0 || r.bottom > innerHeight) { e.scrollIntoView({block: 'center', behavior: 'instant'}); r = e.getBoundingClientRect(); }
  var a = e.closest && e.closest('a[target]'); if (a) a.target = '_self';
  var x = (Math.max(r.left, 0) + Math.min(r.right, innerWidth)) / 2, y = (Math.max(r.top, 0) + Math.min(r.bottom, innerHeight)) / 2;
  var old = document.getElementById('__tpRing'); if (old) old.remove();
  var d = document.createElement('div'); d.id = '__tpRing';
  d.style.cssText = 'position:fixed;z-index:2147483647;pointer-events:none;box-sizing:border-box;width:44px;height:44px;border-radius:50%;background:rgba(255,200,61,.85);border:3px solid #101935;left:' + (x - 22) + 'px;top:' + (y - 22) + 'px';
  document.documentElement.appendChild(d); setTimeout(function(){ d.remove(); }, 650);
  var v = window.visualViewport || {scale: 1, offsetLeft: 0, offsetTop: 0}, k = v.scale * devicePixelRatio;
  return [(x - v.offsetLeft) * k, (y - v.offsetTop) * k].join(' ');
})()""".trim()

    /** For where a real touch can't be made. */
    fun press(ref: Int) = """
(function(){ var e = (window.__tpRefs || [])[$ref]; if (!e || !e.isConnected) return '';
  var r = e.getBoundingClientRect(), x = r.left + r.width / 2, y = r.top + r.height / 2, t = document.elementFromPoint(x, y); if (!t || !(e.contains(t) || t.contains(e))) t = e;
  if (!e.contains(t)) t = e;
  var o = {bubbles: true, cancelable: true, composed: true, view: window, clientX: x, clientY: y, button: 0};
  function p(n, b){ t.dispatchEvent(new PointerEvent(n, Object.assign({pointerId: 1, pointerType: 'touch', isPrimary: true, buttons: b}, o))); }
  function m(n, b){ t.dispatchEvent(new MouseEvent(n, Object.assign({buttons: b}, o))); }
  p('pointerdown', 1);
  try { var h = new Touch({identifier: 1, target: t, clientX: x, clientY: y}); t.dispatchEvent(new TouchEvent('touchstart', {bubbles: true, cancelable: true, composed: true, touches: [h], targetTouches: [h], changedTouches: [h]})); t.dispatchEvent(new TouchEvent('touchend', {bubbles: true, cancelable: true, composed: true, touches: [], targetTouches: [], changedTouches: [h]})); } catch (x) {}
  p('pointerup', 0); m('mousedown', 1); if (t.focus) t.focus(); m('mouseup', 0); t.click(); return 'ok';
})()""".trim()

    /** [text] is a JSON string. For a list it picks the choice with these words. */
    fun fill(ref: Int, text: String, submit: Boolean) = """
(function(){ var e = (window.__tpRefs || [])[$ref], s = $text; if (!e || !e.isConnected) return '';
  function say(n){ e.dispatchEvent(new Event(n, {bubbles: true})); }
  if (e.tagName === 'SELECT') {
    var w = s.toLowerCase().trim(), all = Array.prototype.slice.call(e.options), o = all.find(function(x){ return x.text.trim().toLowerCase() === w; }) || all.find(function(x){ return x.text.toLowerCase().indexOf(w) >= 0; });
    if (!o) return 'no such choice'; e.value = o.value; say('input'); say('change'); return 'ok';
  }
  e.focus();
  if (e.isContentEditable) { document.getSelection().selectAllChildren(e); document.execCommand(s ? 'insertText' : 'delete', false, s); }
  else { Object.getOwnPropertyDescriptor(e.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype, 'value').set.call(e, s); say('input'); say('change'); }
  if ($submit) { ${enter("e")} } return 'ok';
})()""".trim()

    val ENTER = "(function(){ var e = document.activeElement; if (!e) return ''; ${enter("e")} return 'ok'; })()"

    private fun enter(e: String) =
        "var k = {key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true}, go = $e.dispatchEvent(new KeyboardEvent('keydown', k)); $e.dispatchEvent(new KeyboardEvent('keyup', k)); if (go && $e.form) { if ($e.form.requestSubmit) $e.form.requestSubmit(); else $e.form.submit(); }"

    fun scroll(down: Boolean) = """
(function(){ var root = document.scrollingElement || document.documentElement, by = innerHeight * 0.7 * ${if (down) 1 else -1}, was = root.scrollTop; root.scrollBy({top: by, behavior: 'instant'}); if (root.scrollTop !== was) return 'ok';
  for (var e = document.elementFromPoint(innerWidth / 2, innerHeight / 2); e; e = e.parentElement) { var t = e.scrollTop; e.scrollTop += by; if (e.scrollTop !== t) return 'ok'; } return 'end'; })()""".trim()
}
