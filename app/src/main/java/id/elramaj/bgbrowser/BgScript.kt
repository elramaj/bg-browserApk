package id.elramaj.bgbrowser

/**
 * JavaScript yang disuntik ke setiap halaman (sebelum script halaman jalan).
 *
 * 1. Bikin halaman selalu ngira dirinya "visible" (YouTube dkk. nge-pause
 *    video kalau tab-nya hidden).
 * 2. Ngelaporin status play/pause + posisi/durasi ke aplikasi lewat BgBridge.
 * 3. "Nyadap" Media Session API halaman (navigator.mediaSession): judul, artis,
 *    thumbnail, dan handler next/prev/seek yang dipasang situs (YouTube, YT Music,
 *    SoundCloud, dll.), biar bisa dipanggil dari notifikasi & earphone.
 * 4. Nyediain window.__bg = { play, pause, next, prev, seek, volume, quality, top }
 *    buat dipanggil dari Kotlin.
 * 5. Ngasih "kunci" per video (yt:<id>) + lapor posisi tiap 10 detik & saat video
 *    selesai, buat fitur lanjut dari posisi terakhir dan antrean.
 */
object BgScript {
    const val CODE = """
(function () {
  if (window.__bgBrowserPatched) return;
  window.__bgBrowserPatched = true;
  function bridge() { return window.BgBridge; }

  /* ---------- 1. Selalu "visible" ---------- */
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

  /* ---------- 2. Status & posisi media ---------- */
  var current = null;
  /* Kunci unik per video, buat simpan posisi terakhir (yt:<id> atau host+path) */
  function mediaKey() {
    try {
      var u = new URL(location.href);
      var v = u.searchParams.get('v');
      if (v) return 'yt:' + v;
      var s = u.pathname.match(/^\/shorts\/([^\/?#]+)/);
      if (s) return 'yt:' + s[1];
      if (u.hostname.indexOf('youtu.be') >= 0) return 'yt:' + u.pathname.slice(1);
      return u.hostname + u.pathname;
    } catch (e) { return ''; }
  }
  function keyOf(m) { return (m && m.__bgKey) || mediaKey(); }
  function media() {
    if (current && current.isConnected) return current;
    var list = document.querySelectorAll('video,audio');
    for (var i = 0; i < list.length; i++) { if (!list[i].paused) return list[i]; }
    return list[0] || null;
  }
  function reportState(playing) {
    try { if (bridge()) bridge().onState(playing); } catch (e) {}
  }
  function reportPos() {
    var m = media(); if (!m) return;
    var d = m.duration; if (!isFinite(d)) d = -1;
    try { if (bridge()) bridge().onPosition(m.currentTime || 0, d, m.playbackRate || 1, keyOf(m)); } catch (e) {}
  }

  /* Kualitas video YouTube (buat hemat kuota). 'auto' = biarkan YouTube yang atur */
  var wantQuality = 'auto';
  function applyQuality() {
    var p = document.getElementById('movie_player');
    if (!p) return;
    try {
      if (p.setPlaybackQualityRange) p.setPlaybackQualityRange(wantQuality, wantQuality);
      if (wantQuality !== 'auto' && p.setPlaybackQuality) p.setPlaybackQuality(wantQuality);
    } catch (e) {}
  }
  function isMedia(t) { return t && (t.tagName === 'VIDEO' || t.tagName === 'AUDIO'); }
  function onPlay(e) {
    if (isMedia(e.target)) current = e.target;
    reportState(true); reportPos();
    if (e.type === 'playing' && wantQuality !== 'auto') applyQuality();
  }
  function onStop(e) { if (!current || e.target === current) { reportState(false); reportPos(); } }
  function onEnded(e) {
    if (current && e.target !== current) return;
    reportState(false); reportPos();
    try { if (bridge()) bridge().onEnded(keyOf(e.target)); } catch (x) {}
  }
  function onMeta(e) {
    if (isMedia(e.target)) e.target.__bgKey = mediaKey();
    if (wantQuality !== 'auto') applyQuality();
    onPosEvent(e);
  }
  function onPosEvent(e) { if (!current || e.target === current) reportPos(); }
  document.addEventListener('play', onPlay, true);
  document.addEventListener('playing', onPlay, true);
  document.addEventListener('pause', onStop, true);
  document.addEventListener('ended', onEnded, true);
  document.addEventListener('loadedmetadata', onMeta, true);
  ['seeked', 'durationchange', 'ratechange'].forEach(function (ev) {
    document.addEventListener(ev, onPosEvent, true);
  });
  /* Lapor posisi tiap 10 detik selama diputar (buat fitur lanjut dari posisi terakhir) */
  setInterval(function () { var m = media(); if (m && !m.paused) reportPos(); }, 10000);

  /* ---------- 3. Sadap Media Session ---------- */
  var handlers = {};
  var meta = null;
  function sendMeta() {
    try {
      var m = meta || {};
      var art = '', a = m.artwork || [];
      if (a.length) {
        var best = a[0];
        var size = function (x) { return parseInt(String(x.sizes || '0').split('x')[0], 10) || 0; };
        for (var i = 1; i < a.length; i++) { if (size(a[i]) > size(best)) best = a[i]; }
        if (best && best.src) art = new URL(best.src, location.href).href;
      }
      if (bridge()) bridge().onMetadata(String(m.title || ''), String(m.artist || ''), art);
    } catch (e) {}
  }
  if (typeof window.MediaMetadata === 'undefined') {
    window.MediaMetadata = function (init) {
      init = init || {};
      this.title = init.title || ''; this.artist = init.artist || '';
      this.album = init.album || ''; this.artwork = init.artwork || [];
    };
  }
  var ms = navigator.mediaSession;
  if (!ms) {
    ms = {
      playbackState: 'none',
      setActionHandler: function () {}, setPositionState: function () {},
      setCameraActive: function () {}, setMicrophoneActive: function () {}
    };
    try { Object.defineProperty(navigator, 'mediaSession', { value: ms, configurable: true }); } catch (e) {}
  }
  var nativeSet = typeof ms.setActionHandler === 'function' ? ms.setActionHandler.bind(ms) : null;
  try {
    ms.setActionHandler = function (action, handler) {
      handlers[action] = handler;
      if (nativeSet) { try { nativeSet(action, handler); } catch (e) {} }
    };
  } catch (e) {}
  var proto = Object.getPrototypeOf(ms);
  var desc = proto && Object.getOwnPropertyDescriptor(proto, 'metadata');
  try {
    Object.defineProperty(ms, 'metadata', {
      configurable: true,
      get: function () { return meta; },
      set: function (v) {
        meta = v;
        if (desc && desc.set) { try { desc.set.call(ms, v); } catch (e) {} }
        sendMeta();
      }
    });
  } catch (e) {}

  /* ---------- 4. Perintah dari aplikasi ---------- */
  function callHandler(action, details) {
    var h = handlers[action];
    if (typeof h !== 'function') return false;
    try { var d = details || {}; d.action = action; h(d); return true; } catch (e) { return false; }
  }
  function clickFirst(selector) {
    var el = document.querySelector(selector);
    if (el) { el.click(); return true; }
    return false;
  }
  window.__bg = {
    play: function () {
      var m = media();
      if (m) { var p = m.play(); if (p && p.catch) p.catch(function () {}); }
      else callHandler('play');
    },
    pause: function () {
      document.querySelectorAll('video,audio').forEach(function (m) { try { m.pause(); } catch (e) {} });
    },
    next: function () {
      if (callHandler('nexttrack')) return;
      clickFirst('.ytp-next-button, .player-controls-next-button, ' +
        'button[aria-label*="Next" i], button[aria-label*="berikutnya" i]');
    },
    prev: function () {
      if (callHandler('previoustrack')) return;
      var m = media();
      if (m && m.currentTime > 3) m.currentTime = 0; else history.back();
    },
    seek: function (sec) {
      if (!callHandler('seekto', { seekTime: sec, fastSeek: false })) {
        var m = media(); if (m) m.currentTime = sec;
      }
      setTimeout(reportPos, 300);
    },
    volume: function (v) {
      document.querySelectorAll('video,audio').forEach(function (m) { try { m.volume = v; } catch (e) {} });
    },
    quality: function (q) { wantQuality = q || 'auto'; applyQuality(); },
    top: function () { try { window.scrollTo(0, 0); } catch (e) {} }
  };
})();
"""
}
