// 페이지의 입력칸을 누르면 앱이 자기 입력창을 띄우고, 쓴 글을 여기로 넣는다.
// 페이지 안에서 바로 쓰면 영상 플레이어가 선택을 가져가 TV 키보드가 닫히는 곳이 있다.
(function () {
  if (window.__tvEdit || window !== window.top) return;
  var el = null, at = 0;
  function editable(e) {
    return e && !e.readOnly && !e.disabled && (e.tagName === 'TEXTAREA' ||
      e.tagName === 'INPUT' && /^(text|search|url|email|tel|password|number)$/.test(e.type));
  }
  function note(e) {
    var t = e.composedPath()[0];
    if (!editable(t)) return;
    t.inputMode = 'none'; // 페이지가 부르는 키보드가 먼저 떴다 닫히지 않게 한다.
    el = t;
    at = performance.now();
  }
  ['pointerdown', 'click', 'focusin'].forEach(function (n) { window.addEventListener(n, note, true); });

  // 방금 누른 입력칸의 내용. 없으면 null.
  window.__tvEdit = function () {
    if (!el || !el.isConnected || performance.now() - at > 1500) return null;
    at = -1e9;
    el.blur();
    var secret = el.type === 'password';
    return { text: secret ? '' : el.value, hint: el.placeholder || '', type: el.type, search: search() };
  };

  // 검색칸이면 쓰고 바로 찾는다. 로그인처럼 칸이 여럿이면 채우기만 한다.
  function search() {
    if (el.type === 'password' || el.tagName === 'TEXTAREA') return false;
    if (el.type === 'search' || !el.form) return true;
    return [].filter.call(el.form.elements, function (e) { return editable(e) && e.offsetWidth; }).length < 2;
  }

  window.__tvType = function (text) {
    if (!el || !el.isConnected) return;
    var go = search();
    Object.getOwnPropertyDescriptor(Object.getPrototypeOf(el), 'value').set.call(el, text);
    ['input', 'change'].forEach(function (n) { el.dispatchEvent(new Event(n, { bubbles: true })); });
    if (!go) return;
    var enter = { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true };
    var ok = el.dispatchEvent(new KeyboardEvent('keydown', enter)) && el.dispatchEvent(new KeyboardEvent('keypress', enter));
    el.dispatchEvent(new KeyboardEvent('keyup', enter));
    if (ok && el.form) el.form.requestSubmit ? el.form.requestSubmit() : el.form.submit();
  };
})();
