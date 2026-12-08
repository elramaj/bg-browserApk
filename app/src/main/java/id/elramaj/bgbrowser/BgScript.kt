package id.elramaj.bgbrowser

/**
 * JavaScript yang disuntik ke setiap halaman (sebelum script halaman jalan).
 *
 * 1. Bikin halaman selalu ngira dirinya "visible" (YouTube dkk. nge-pause
 *    video kalau tab-nya hidden).
 * 2. Ngelaporin status play/pause ke aplikasi lewat BgBridge, buat notifikasi.
 */
object BgScript {
    const val CODE = """
(function () {
  if (window.__bgBrowserPatched) return;
  window.__bgBrowserPatched = true;

  function def(obj, prop, val) {
    try { Object.defineProperty(obj, prop, { get: function () { return val; }, configurable: true }); } catch (e) {}
  }
  def(document, 'hidden', false);
  def(document, 'webkitHidden', false);
  def(document, 'visibilityState', 'visible');
  def(document, 'webkitVisibilityState', 'visible');
  try { document.hasFocus = function () { return true; }; } catch (e) {}

  var block = function (e) { e.stopImmediatePropagation(); };
  document.addEventListener('visibilitychange', block, true);
  document.addEventListener('webkitvisibilitychange', block, true);
  window.addEventListener('pagehide', block, true);
  window.addEventListener('blur', block, true);

  function report(playing) {
    try { if (window.BgBridge) window.BgBridge.onState(playing); } catch (e) {}
  }
  document.addEventListener('playing', function () { report(true); }, true);
  document.addEventListener('play', function () { report(true); }, true);
  document.addEventListener('pause', function () { report(false); }, true);
  document.addEventListener('ended', function () { report(false); }, true);
})();
"""

    const val PLAY =
        "document.querySelectorAll('video,audio').forEach(function(m){try{m.play()}catch(e){}});"

    const val PAUSE =
        "document.querySelectorAll('video,audio').forEach(function(m){try{m.pause()}catch(e){}});"
}
