// 팝업, 가짜 클릭, 배너를 막는다. 사이트를 가리지 않으므로 광고가 확실한 것만 건드린다.
(function () {
  if (window.__tvAdblock) return;
  window.__tvAdblock = true;

  // wss 연결은 앱의 요청 차단을 거치지 않으므로 여기서 없는 주소로 돌린다. 사이트에는 접속 실패로 보인다.
  if (window.WebSocket) window.WebSocket = new Proxy(window.WebSocket, {
    construct: function (target, args, self) {
      if (/^wss?:\/\/([^/?#]*\.)?tracker\.(bunny-frame\.online|openwebtorrent\.com)\.?([:/?#]|$)/i.test(String(args[0]))) args[0] = 'wss://blocked.invalid/';
      return Reflect.construct(target, args, self);
    }
  });

  // a.example.co.kr과 example.co.kr을 같은 사이트로 본다.
  function site(host) {
    var p = host.toLowerCase().split('.');
    var two = p.length > 2 && p[p.length - 1].length === 2 && /^(co|com|net|org|or|go|gov|ac|edu|ne|pe|re)$/.test(p[p.length - 2]);
    return p.slice(two ? -3 : -2).join('.');
  }
  function external(url) {
    try {
      var u = new URL(url, location.href);
      return /^https?:$/.test(u.protocol) && site(u.hostname) !== site(location.hostname);
    } catch (e) { return false; }
  }

  // 본편 앞의 짧은 영상 광고. 본편과 같은 서버에서 오므로 막지 않고 끝으로 넘겨 본편이 이어지게 한다.
  // 다른 사이트의 짧은 영상을 건너뛰지 않게 이 플레이어에서만 한다.
  if (/(^|\.)bunny-[a-z]+\.[a-z]+$/.test(location.hostname)) document.addEventListener('playing', function (e) {
    var v = e.target, tries = v.__tvSkip && v.__tvSkip.src === v.currentSrc ? v.__tvSkip.n : 0;
    if (!(v.duration > 1 && v.duration <= 31) || v.currentTime > v.duration - 1 || tries >= 3) return;
    v.__tvSkip = { src: v.currentSrc, n: tries + 1 };
    v.currentTime = v.duration - 0.5; // 플레이어가 되돌리면 멈추지 않고 그대로 재생되게 조금 남긴다.
  }, true);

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

  // 덜 읽은 페이지에서는 본문을 감싼 상자도 광고만 든 것처럼 보이므로,
  // 숨긴 상자 안의 내용이 달라지면 되돌리고 다시 판단한다.
  var boxes = [];
  function size(el) { return el.getElementsByTagName('*').length + ':' + el.textContent.length; }
  function hideBox(el) {
    if (boxes.some(function (b) { return b.el === el; })) return;
    boxes.push({ el: el, size: size(el), display: el.style.display });
    hide(el);
  }
  function recheck() {
    boxes = boxes.filter(function (b) {
      if (!b.el.isConnected) return false;
      if (size(b.el) === b.size) return true;
      b.el.style.display = b.display;
      add(b.el);
      return false;
    });
  }

  // 광고 그림의 주소를 앱에 알려, 다음부터는 받지 않게 한다.
  function report(img) {
    var url = img.currentSrc || img.src;
    if (window.tvAds && /^https?:/.test(url)) window.tvAds.postMessage(url);
  }

  // 다른 사이트로 가는 그림 링크 중 가로로 긴 배너이거나 화면에 떠 있는 것.
  // 크기는 그림을 받기 시작해야 알 수 있으므로 그때까지 가려 둔다.
  var waiting = new Set();
  function checkImage(img) {
    var a = img.closest('a[href]');
    var ad = false;
    if (a && external(a.href) && !a.textContent.trim()) {
      var r = img.getBoundingClientRect();
      if (r.width >= 200) {
        ad = r.width >= r.height * 3 && r.height > 0;
        for (var n = a; n && n !== document.body && !ad; n = n.parentElement) ad = getComputedStyle(n).position === 'fixed';
      }
      // 앱이 막은 광고 그림은 1x1로 온다.
      if (img.naturalWidth === 1) ad = true;
      else if (ad) report(img);
      if (!ad && !img.complete && !img.naturalWidth) {
        if (!waiting.has(img)) {
          waiting.add(img);
          img.style.setProperty('visibility', 'hidden', 'important');
          if (waiting.size === 1) setTimeout(poll, 50);
        }
        return;
      }
    }
    if (waiting.delete(img)) img.style.removeProperty('visibility');
    if (ad) hideBox(a);
  }
  function poll() {
    waiting.forEach(function (img) { if (img.isConnected) checkImage(img); else waiting.delete(img); });
    if (waiting.size) setTimeout(poll, 50);
  }

  // "필수 구독", "텔레그램" 같은 가로로 긴 홍보 띠. 그 띠만 감싼 상자도 함께 숨긴다.
  function checkStrip(a) {
    var t = a.textContent.replace(/\s+/g, '');
    if (t.length > 40 || !(/필수구독/.test(t) || external(a.href) && /구독|대피소|텔레그램/.test(t))) return;
    var r = a.getBoundingClientRect();
    if (r.width < innerWidth * 0.6 || r.height > 200) return;
    var box = a;
    while (box.parentElement && box.parentElement !== document.body && box.parentElement.childElementCount === 1) box = box.parentElement;
    hideBox(box);
  }

  // "오늘 그만보기" 글자가 든 떠 있는 상자
  function checkPopup(el) {
    if (el.childElementCount > 2) return;
    var t = el.textContent.replace(/\s+/g, '');
    if (t.length > 16 || !/오늘(은|하루)?(동안)?(이창을?)?(다시)?(그만보|안보기|안보이|열지않|보지않)/.test(t)) return;
    var box = null;
    for (var n = el; n && n !== document.body; n = n.parentElement) {
      if (!/fixed|absolute/.test(getComputedStyle(n).position)) continue;
      // 화면을 거의 다 덮는 상자는 팝업이 아니라 페이지일 수 있다. 안내 글만 짧게 든 것은 팝업을 띄우려고 덮은 막이다.
      var r = n.getBoundingClientRect();
      if (r.width >= innerWidth * 0.95 && r.height >= innerHeight * 0.95 && (n.textContent.replace(/\s+/g, '').length > 400 || n.querySelectorAll('img').length > 5) ||
        n.querySelector('video,iframe')) break;
      box = n;
    }
    if (!box) return;
    box.querySelectorAll('img').forEach(function (img) { if (img.getBoundingClientRect().width >= 200) report(img); });
    hideBox(box);
    // 막을 따로 깔아 둔 곳은 막도 치우고, 팝업이 잠근 스크롤을 푼다.
    [].forEach.call(box.parentElement.children, function (e) {
      var r = e.getBoundingClientRect();
      if (e !== box && getComputedStyle(e).position === 'fixed' && r.width >= innerWidth * 0.95 && r.height >= innerHeight * 0.95 &&
        !e.textContent.trim() && !e.querySelector('img,video,iframe')) hide(e);
    });
    if (!document.getElementById('__tvscroll')) {
      var s = document.createElement('style');
      s.id = '__tvscroll';
      s.textContent = 'html{overflow-y:auto!important}body{overflow-y:visible!important}';
      document.head.appendChild(s);
    }
  }

  var FRAMES = 'ins.adsbygoogle,iframe[src*="doubleclick.net"],iframe[src*="googlesyndication.com"]';
  var TARGETS = 'a,button,span,div,p,label,img,ins,iframe';
  function check(el) {
    if (!el.isConnected) return;
    if (el.tagName === 'IMG') checkImage(el);
    else if (el.matches(FRAMES)) hide(el);
    else if (el.matches(TARGETS)) {
      if (el.tagName === 'A' && el.href) checkStrip(el);
      checkPopup(el);
    }
  }

  // 새로 들어온 것만 화면에 그려지기 직전에 확인한다. 매번 전체를 훑으면 느린 TV에서 광고가 비친다.
  var fresh = new Set(), pending = false, scanning = false, busyUntil = performance.now() + 15000;
  function add(el) {
    if (fresh.has(el)) return; // 이미 넣었으면 안쪽도 들어 있다.
    fresh.add(el);
    el.querySelectorAll(TARGETS).forEach(function (e) { fresh.add(e); });
    schedule();
  }
  function schedule() {
    if (!pending) { pending = true; requestAnimationFrame(run); }
  }
  function run() {
    recheck();
    var list = fresh;
    fresh = new Set();
    pending = false;
    list.forEach(check);
  }
  // 스타일이 늦게 바뀌어 놓친 것은 전체를 훑어 찾는다. 페이지가 뜰 때는 0.5초, 그 뒤에는 5초에 한 번만 하고,
  // 전체화면으로 영상을 볼 때는 TV가 느려지지 않게 하지 않는다.
  function scan() {
    if (scanning || document.fullscreenElement) return;
    scanning = true;
    setTimeout(function () { scanning = false; if (document.body && !document.fullscreenElement) add(document.body); }, performance.now() < busyUntil ? 500 : 5000);
  }
  // 문서가 비어 있을 때부터 지켜본다.
  new MutationObserver(function (records) {
    records.forEach(function (r) {
      if (r.type === 'attributes') return add(r.target);
      r.addedNodes.forEach(function (n) {
        if (n.nodeType === 1) add(n);
        else if (n.nodeType === 3 && r.target.nodeType === 1 && r.target !== document.body) { fresh.add(r.target); schedule(); }
      });
    });
    scan();
  }).observe(document, { childList: true, subtree: true, attributes: true, attributeFilter: ['src'] });
  document.addEventListener('load', scan, true);
  window.addEventListener('load', function () { busyUntil = performance.now() + 5000; scan(); });
  document.addEventListener('fullscreenchange', scan);
})();
