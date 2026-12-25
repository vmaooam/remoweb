// 팝업, 가짜 클릭, 배너를 막는다. 사이트를 가리지 않으므로 광고가 확실한 것만 건드린다.
(function () {
  if (window.__tvAdblock) return;
  window.__tvAdblock = true;

  // a.example.co.kr과 example.co.kr을 같은 사이트로 본다.
  function site(host) {
    var p = host.toLowerCase().split('.');
    var two = p.length > 2 && p[p.length - 1].length === 2 && p[p.length - 2].length <= 3;
    return p.slice(two ? -3 : -2).join('.');
  }
  function external(url) {
    try {
      var u = new URL(url, location.href);
      return /^https?:$/.test(u.protocol) && site(u.hostname) !== site(location.hostname);
    } catch (e) { return false; }
  }

  // 새 창: 같은 사이트만 허용한다. 빈 창을 먼저 열고 주소를 넣는 팝업도 막는다.
  var open = window.open;
  window.open = function (url) {
    if (!url || /^(about|javascript|data):/i.test(url) || external(url)) return null;
    return open.apply(window, arguments);
  };

  // 다른 사이트를 새 창으로 여는 링크 중 스크립트가 누른 것과 글자 없는 것(배너, 투명 덮개)을 막는다.
  document.addEventListener('click', function (e) {
    var a = e.target && e.target.closest && e.target.closest('a[target="_blank"]');
    if (a && external(a.href) && (!e.isTrusted || !a.textContent.trim())) {
      e.preventDefault();
      e.stopImmediatePropagation();
    }
  }, true);

  function hide(el) { el.style.setProperty('display', 'none', 'important'); }

  function clean() {
    document.querySelectorAll('ins.adsbygoogle,iframe[src*="doubleclick.net"],iframe[src*="googlesyndication.com"]').forEach(hide);
    // 다른 사이트로 가는 그림 링크 중 가로로 긴 배너이거나 화면에 떠 있는 것
    document.querySelectorAll('a[href] img').forEach(function (img) {
      var a = img.closest('a');
      if (!external(a.href) || a.textContent.trim()) return;
      var r = img.getBoundingClientRect();
      if (r.width < 200) return;
      var floating = false;
      for (var n = a; n && n !== document.body; n = n.parentElement) if (getComputedStyle(n).position === 'fixed') floating = true;
      if (floating || r.width >= r.height * 3) hide(a);
    });
    // "필수 구독", "텔레그램" 같은 가로로 긴 홍보 띠. 그 띠만 감싼 상자도 함께 숨긴다.
    document.querySelectorAll('a[href]').forEach(function (a) {
      var t = a.textContent.replace(/\s+/g, '');
      if (t.length > 40 || !(/필수구독/.test(t) || external(a.href) && /구독|대피소|텔레그램/.test(t))) return;
      var r = a.getBoundingClientRect();
      if (r.width < innerWidth * 0.6 || r.height > 200) return;
      var box = a;
      while (box.parentElement && box.parentElement !== document.body && box.parentElement.childElementCount === 1) box = box.parentElement;
      hide(box);
    });
    // "오늘 그만보기" 글자가 든 떠 있는 상자
    document.querySelectorAll('a,button,span,div,p,label').forEach(function (el) {
      if (el.childElementCount > 2) return;
      var t = el.textContent.replace(/\s+/g, '');
      if (t.length > 16 || !/오늘(하루)?(그만|안|열지|보지)/.test(t)) return;
      var box = null;
      for (var n = el; n && n !== document.body; n = n.parentElement) if (/fixed|absolute/.test(getComputedStyle(n).position)) box = n;
      if (!box || box.querySelector('video')) return;
      hide(box);
    });
  }

  // 페이지가 뜨는 동안에는 화면에 그려지기 직전에 지워 광고가 비치지 않게 하고, 그 뒤에는 0.5초에 한 번만 살핀다.
  // 느린 TV에서 페이지가 늦게 뜨지 않도록, 지우는 데 걸린 시간의 5배만큼은 쉰다.
  var pending = false, restUntil = 0, busyUntil = performance.now() + 10000;
  function run() {
    pending = false;
    if (!document.body) return;
    var begin = performance.now();
    clean();
    var end = performance.now();
    restUntil = end + (end - begin) * 5;
  }
  function schedule() {
    if (pending) return;
    pending = true;
    var now = performance.now();
    if (now > busyUntil) setTimeout(run, 500);
    else if (now >= restUntil) requestAnimationFrame(run);
    else setTimeout(function () { requestAnimationFrame(run); }, restUntil - now);
  }
  // 문서가 비어 있을 때부터 지켜본다.
  new MutationObserver(schedule).observe(document, { childList: true, subtree: true });
  // 그림은 다 받아야 크기를 알 수 있다.
  document.addEventListener('load', schedule, true);
  window.addEventListener('load', function () { busyUntil = performance.now() + 5000; schedule(); });
  schedule();
})();
