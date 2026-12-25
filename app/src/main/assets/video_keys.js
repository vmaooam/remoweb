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

  // cmd: 'toggle' 또는 이동할 초
  window.__tvVideo = function (cmd) {
    var el = document.fullscreenElement;
    if (el && el.tagName === 'IFRAME') return send(el, cmd);
    var root = el || document;
    var v = root.tagName === 'VIDEO' ? root : largest(find(root.shadowRoot || root, 'VIDEO'));
    if (!v) return find(root.shadowRoot || root, 'IFRAME').forEach(function (f) { send(f, cmd); });
    if (cmd === 'toggle') { if (v.paused) v.play(); else v.pause(); }
    else v.currentTime = Math.max(0, Math.min(v.duration || 0, v.currentTime + cmd));
  };
  function send(frame, cmd) { frame.contentWindow.postMessage({ __tvVideo: cmd }, '*'); }

  // 재생 중인 영상, 없으면 가장 큰 영상, 그것도 없으면 화면의 1/5이 넘는 iframe을 전체화면으로 만든다.
  window.__tvFullscreen = function () {
    if (document.fullscreenElement) return;
    var all = find(document, 'VIDEO').filter(area);
    var el = largest(all.filter(function (v) { return !v.paused; })) || largest(all) ||
      largest(find(document, 'IFRAME').filter(function (f) { return area(f) > innerWidth * innerHeight / 5; }));
    if (el) el.requestFullscreen();
  };

  window.addEventListener('message', function (e) {
    if (e.data && e.data.__tvVideo && e.source === window.parent && window !== window.parent) window.__tvVideo(e.data.__tvVideo);
  });
})();
