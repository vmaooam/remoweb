// 영상이 재생 중인 것을 30초마다 앱에 알려 화면을 켜 두게 한다.
(function () {
  if (!window.tvPlaying || window.__tvPlaying) return;
  window.__tvPlaying = true;
  var told = -1e9;
  document.addEventListener('timeupdate', function (e) {
    var now = performance.now();
    if (e.target.paused || now - told < 30000) return;
    told = now;
    tvPlaying.postMessage('');
  }, true);

  // 어떤 영상이 틀어졌는지 한 번씩 기록한다. 본편 앞에 나오는 광고를 길이와 서버로 찾기 위해서다.
  document.addEventListener('playing', function (e) {
    var v = e.target, key = v.currentSrc + ' ' + Math.round(v.duration);
    if (v.__tvKey === key) return;
    v.__tvKey = key;
    var s = Math.round(v.duration), src = v.currentSrc, from = [];
    if (/^https?:/.test(src)) from = [new URL(src).hostname + '/…/' + new URL(src).pathname.split('/').pop().slice(0, 40)];
    else performance.getEntriesByType('resource').slice().reverse().forEach(function (r) {
      // 주소를 숨긴 영상은 방금 조각을 받아 온 서버를 적는다.
      if (!/^(xmlhttprequest|fetch)$/.test(r.initiatorType) || performance.now() - r.startTime > 20000) return;
      var host = new URL(r.name).hostname;
      if (from.indexOf(host) < 0 && from.length < 4) from.push(host);
    });
    tvPlaying.postMessage('영상 재생 · 길이 ' + (isFinite(s) ? Math.floor(s / 60) + ':' + ('0' + s % 60).slice(-2) : '모름') +
      ' · 페이지 ' + location.hostname + ' · 서버 ' + (from.join(', ') || '모름'));
  }, true);
})();
