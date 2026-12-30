// 웹페이지 영상을 리모컨으로 조작한다. 영상이 iframe 안에 있으면 그 안으로 명령을 넘긴다.
(function () {
  if (window.__tvVideo) return;
  function find(root, tag) {
    var out = [];
    root.querySelectorAll('*').forEach(function (e) {
      if (e.tagName === tag) out.push(e);
      if (e.shadowRoot) out = out.concat(find(e.shadowRoot, tag));
    });
    return out;
  }
  function area(e) { var r = e.getBoundingClientRect(); return r.width * r.height; }
  function largest(list) { return list.sort(function (a, b) { return area(b) - area(a); })[0]; }

  // cmd: 'toggle', 이동할 초, 지금 위치를 앱에 알리는 'where', 막힌 곳을 넘기는 { unstick: 횟수, from: 새로고침 전 위치, skip: 넘길 초 }
  window.__tvVideo = function (cmd) {
    var el = document.fullscreenElement;
    if (el && el.tagName === 'IFRAME') return send(el, cmd);
    var root = el || document;
    var v = root.tagName === 'VIDEO' ? root : largest(find(root.shadowRoot || root, 'VIDEO'));
    if (!v) return find(root.shadowRoot || root, 'IFRAME').forEach(function (f) { send(f, cmd); });
    if (cmd === 'toggle') { if (v.paused) v.play(); else { v.pause(); ahead(v); } }
    else if (cmd === 'where') { if (window.tvPlaying && isFinite(v.duration)) tvPlaying.postMessage(v.currentTime + ' ' + v.duration); }
    else if (cmd.unstick) unstick(v, cmd.unstick, cmd.from, cmd.skip);
    else v.currentTime = Math.max(0, Math.min(v.duration || 0, v.currentTime + cmd));
  };
  // 멈춰 둔 동안 앞으로 몇 초를 받아 두었는지 2초마다 앱에 알린다.
  function ahead(v) {
    if (!v.paused || !v.isConnected || !window.tvPlaying || !isFinite(v.duration)) return;
    var t = v.currentTime, s = 0;
    for (var i = 0; i < v.buffered.length; i++) if (v.buffered.start(i) <= t + 0.5 && v.buffered.end(i) > t) s = v.buffered.end(i) - t;
    tvPlaying.postMessage(t + ' ' + v.duration + ' ' + s);
    clearTimeout(v.__tvAhead);
    v.__tvAhead = setTimeout(ahead, 2000, v);
  }
  // 앱이 영상이 막혔을 만할 때 2초마다 부른다. 서버가 못 주는 조각에 걸려 ticks번 내리 그대로면 skip초 앞으로 넘긴다.
  // 막힌 조각의 맨 앞에서 멈추므로 조각 길이(보통 4~6초)보다 덜 넘기면 소용없다. 플레이어는 최대 8초 쉬었다가 다시 받으므로
  // 10초를 더 기다려 보고, 그래도 막혀 있거나 skip이 0이면 앱에 알린다. 짧은 광고는 건드리지 않는다.
  // 새로고침한 뒤 첫 조각부터 막히면 0초에 머무르므로, 그때는 새로고침 전 위치에서 넘긴다.
  function unstick(v, ticks, from, skip) {
    var s = v.__tvStuck || (v.__tvStuck = { at: -1, same: 0 }), at = v.currentTime, t = at || from;
    s.same = !v.paused && !v.ended && v.duration > 60 && t > 0 && at === s.at ? s.same + 1 : 0;
    if (at !== s.at) s.skipped = false; // 풀려서 재생되고 있다.
    s.at = at;
    if (s.same < (s.skipped ? 5 : ticks) || t + skip >= v.duration) return;
    s.same = 0;
    s.skipped = skip > 0 && !s.skipped;
    if (s.skipped) {
      v.currentTime = t + skip;
      s.at = v.currentTime;
    }
    if (window.tvPlaying) tvPlaying.postMessage('막힌 곳 ' + (s.skipped ? '넘김' : '못 넘김') + ' · ' + Math.round(t) + '초');
  }
  function send(frame, cmd) { frame.contentWindow.postMessage({ __tvVideo: cmd }, '*'); }

  // 재생 중인 영상, 없으면 가장 큰 영상, 그것도 없으면 화면의 1/5이 넘는 iframe을 전체화면으로 만든다.
  window.__tvFullscreen = function () {
    if (document.fullscreenElement) return;
    var all = find(document, 'VIDEO').filter(area);
    var el = largest(all.filter(function (v) { return !v.paused; })) || largest(all) ||
      largest(find(document, 'IFRAME').filter(function (f) { return area(f) > innerWidth * innerHeight / 5; }));
    if (el) box(el).requestFullscreen();
    return !!el;
  };

  // 영상 자체가 아니라 감싼 상자를 키운다. 사이트가 끊긴 영상을 새로 만들어 끼워도 전체화면이 풀리지 않고,
  // 영상만 키우면 무시되는 색감 필터도 적용된다.
  function box(el) {
    var b = el.parentElement;
    if (!b || b === document.body || el.getRootNode() !== document) return el;
    for (var p = b.parentElement; p && p !== document.body && area(p) >= area(el) * 0.9 && area(p) <= area(el) * 1.1; p = p.parentElement) b = p;
    document.querySelectorAll('[data-tvfs]').forEach(function (e) { e.removeAttribute('data-tvfs'); });
    for (var m = el.parentElement; m !== b; m = m.parentElement) m.setAttribute('data-tvfs', 'in');
    b.setAttribute('data-tvfs', el.tagName);
    if (!document.getElementById('__tvfs')) {
      var s = document.createElement('style');
      s.id = '__tvfs';
      s.textContent = '[data-tvfs]:fullscreen{background:#000!important;padding:0!important}' +
        '[data-tvfs]:fullscreen [data-tvfs=in]{transform:none!important;filter:none!important;contain:none!important}' +
        '[data-tvfs=VIDEO]:fullscreen video,[data-tvfs=IFRAME]:fullscreen iframe{position:fixed!important;top:0!important;left:0!important;' +
        'width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;margin:0!important;transform:none!important;object-fit:contain!important}';
      document.head.appendChild(s);
    }
    return b;
  }

  window.addEventListener('message', function (e) {
    if (e.data && e.data.__tvVideo && e.source === window.parent && window !== window.parent) window.__tvVideo(e.data.__tvVideo);
  });
})();
