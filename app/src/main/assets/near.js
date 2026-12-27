// 이전/다음 영상 버튼을 찾아 누른다. 버튼이 iframe 안의 플레이어에 있을 수 있어 그 안까지 찾는다.
(function () {
  if (window.__tvNear) return;
  var WORD = { prev: '이전|prev|previous', next: '다음|next' };
  var PRESS = 'a,button,[role=button],[onclick]';
  var frames = [], asked = 0; // iframe이 알려준 결과

  function names(e) { return (e.getAttribute('class') || '') + ' ' + e.id; }
  function label(e) {
    var img = e.querySelector('img[alt]');
    return [e.innerText, e.title, e.getAttribute('aria-label'), img && img.alt].join(' ').replace(/\s+/g, ' ').trim();
  }
  function dead(e) {
    var href = e.getAttribute('href');
    return e.disabled || e.getAttribute('aria-disabled') === 'true' || /(^|\s)disabled(\s|$)/.test(names(e)) ||
      !e.onclick && (href === '' || href === '#' || /^http/.test(e.href) && e.href.split('#')[0] === location.href.split('#')[0]);
  }
  function score(e, w) {
    var text = label(e), shown = e.getClientRects().length;
    // TV 화면에서만 감춰 둔 버튼도 이름이 분명하면 쓴다. 보이는 것이 먼저다.
    if (e.rel === (w === WORD.next ? 'next' : 'prev') ||
      new RegExp('(' + w + ')\\s*(화|회|편|영상|동영상|에피소드|episode|video)(?=보기|로|[^가-힣]|$)', 'i').test(text)) return shown ? 3 : 2;
    // 낱말만 있거나 그림뿐인 버튼. 배너 넘기기와 목록·댓글의 쪽 넘기기는 뺀다.
    if (!shown || e.closest('[class*=swiper],[class*=slick],[class*=carousel],[class*=slide],[class*=pagination],[class*=paging],[class*=comment]')) return 0;
    if (new RegExp('^\\W*(' + w + ')[^\\w가-힣]*$', 'i').test(text.replace(/[^\x00-\x7f가-힣]/g, ''))) return 1;
    return !text && new RegExp('(^|[-_\\s])(' + w + ')([-_\\s]|$)', 'i').test(names(e)) ? 1 : 0;
  }
  function all() {
    var out = [].slice.call(document.querySelectorAll(PRESS));
    // 플레이어는 버튼을 div나 span으로 만들기도 한다.
    document.querySelectorAll('div,span,li,i,svg').forEach(function (e) {
      if (!e.closest(PRESS) && (!e.children.length && /이전|다음|prev|next/i.test(e.textContent) && e.textContent.length < 20 || /prev|next/i.test(names(e)) && !e.querySelector(PRESS))) out.push(e);
    });
    return out;
  }
  function find(side) {
    var best = { score: 0 };
    all().forEach(function (e) {
      var s = dead(e) ? 0 : score(e, WORD[side]);
      if (s > best.score) best = { el: e, score: s };
    });
    return best;
  }
  function look() {
    var seen = all().map(function (e) { return e.tagName + '.' + (e.getAttribute('class') || '') + ' ' + label(e).slice(0, 20); })
      .filter(function (t) { return /이전|다음|prev|next|\d+\s*[화회]/i.test(t); }).slice(0, 5).join(' | ');
    return { prev: find('prev').score, next: find('next').score, seen: seen, link: { prev: link('prev'), next: link('next') }, what: { prev: what('prev'), next: what('next') } };
  }
  /** 로그에 남길 버튼 설명. 주소는 마지막 부분만 적는다. */
  function what(side) {
    var e = find(side).el;
    return e ? e.tagName + '.' + (e.getAttribute('class') || '').slice(0, 40) + ' ' + label(e).slice(0, 20) +
      (/^http/.test(e.href) ? ' → ' + e.pathname.split('/').pop().slice(0, 40) : ' → 주소 없음') : '';
  }
  /** 버튼에 걸린 주소. 누르는 것이 듣지 않을 때 직접 연다. */
  function link(side) {
    var best = { score: 0 };
    document.querySelectorAll('a[href]').forEach(function (e) {
      var s = /^http/.test(e.href) && !dead(e) ? score(e, WORD[side]) : 0;
      if (s > best.score) best = { url: e.href, score: s };
    });
    return best.url;
  }
  function askFrames() {
    document.querySelectorAll('iframe').forEach(function (f) { f.contentWindow.postMessage({ __tvNear: 'ask' }, '*'); });
  }

  // 먼저 __tvNearAsk로 iframe에 물어보고, 잠시 뒤 __tvNear로 모은 결과를 본다.
  window.__tvNearAsk = function () { frames = []; askFrames(); };
  window.__tvNear = function () {
    var list = [look()].concat(frames.map(function (f) { return f.found; }));
    return {
      prev: list.some(function (r) { return r.prev; }), next: list.some(function (r) { return r.next; }),
      seen: list.map(function (r) { return r.seen; }).filter(Boolean).join(' || ')
    };
  };
  // again: 눌러도 넘어가지 않았을 때. 이 페이지, 플레이어 순서로 주소를 찾아 연다.
  window.__tvGo = function (side, again) {
    if (again) {
      var urls = [link(side)].concat(frames.map(function (f) { return f.found.link[side]; })).filter(Boolean);
      if (urls.length) location.href = urls[0];
      return urls.length > 0;
    }
    var from = null, here = look(), top = here[side], text = '페이지 ' + here.what[side];
    frames.forEach(function (f) { if (f.found[side] > top) { top = f.found[side]; from = f.win; text = '플레이어 ' + f.found.what[side]; } });
    asked = performance.now();
    if (from) from.postMessage({ __tvNear: side }, '*'); else press(side);
    return text;
  };
  function press(side) {
    var e = find(side).el;
    if (!e) return;
    // 새 창은 앱이 열지 않고, iframe은 바깥 페이지를 마음대로 옮기지 못한다.
    if (window !== window.top && /^http/.test(e.href) && e.target && e.target !== '_self') return window.top.postMessage({ __tvNear: 'open', url: e.href }, '*');
    if (e.target === '_blank') e.target = '_self';
    e.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, view: window }));
  }

  window.addEventListener('message', function (e) {
    var m = e.data && e.data.__tvNear;
    if (!m) return;
    if (window === window.top) {
      if (m === 'open') { if (performance.now() - asked < 3000 && /^https?:/.test(e.data.url)) location.href = e.data.url; }
      else if (typeof m === 'object') frames.push({ win: e.source, found: m });
    } else if (m === 'ask') {
      askFrames();
      window.top.postMessage({ __tvNear: look() }, '*');
    } else if (e.source === window.top && WORD[m]) press(m);
  });
})();
