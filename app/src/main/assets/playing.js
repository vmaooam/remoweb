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
})();
