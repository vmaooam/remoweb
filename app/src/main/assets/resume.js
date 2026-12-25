// 긴 영상의 재생 위치를 앱에 알리고, 다시 열면 보던 곳으로 옮긴다. 사이트가 이미 이어줬으면 건드리지 않는다.
(function () {
  if (!window.tvPos || tvPos.onmessage) return;
  var states = new WeakMap(), asking = null;
  tvPos.onmessage = function (e) {
    var v = asking, s = v && states.get(v), t = Number(e.data);
    asking = null;
    if (!s) return;
    s.ready = true;
    // 건너뛸 수 없는 영상은 옮기면 0초로 돌아가므로 그대로 둔다.
    var end = v.seekable.length ? v.seekable.end(v.seekable.length - 1) : 0;
    if (t && t < end && v.currentTime < t - 30) v.currentTime = t;
  };
  // 같은 영상 칸에 다른 영상을 넣으면 처음부터 다시 확인한다.
  document.addEventListener('emptied', function (e) { states.delete(e.target); }, true);
  document.addEventListener('timeupdate', function (e) {
    var v = e.target, d = v.duration, s = states.get(v), now = performance.now();
    if (v.paused || v.seeking || !isFinite(d) || d < 300) return; // 짧은 광고와 예고편은 뺀다.
    if (!s) return states.set(v, { since: now, sent: now, ready: false });
    if (!s.ready) {
      // 사이트가 스스로 이어줄 시간을 3초 준다. 답을 받기 전에는 저장하지 않아야 0초로 덮어쓰지 않는다.
      if (now - s.since > 3000 && !asking) { asking = v; tvPos.postMessage('? ' + d); }
    } else if (now - s.sent > 5000) {
      s.sent = now;
      tvPos.postMessage(v.currentTime + ' ' + d);
    }
  }, true);
})();
