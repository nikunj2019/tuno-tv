/*
 * Experimental, opt-in 2 x 2 live view. Four independent HTML video surfaces.
 * No AVPlay mixing, portal credentials, reconnection loops or silent fallbacks.
 */
(function () {
  'use strict';

  var mix = null;
  var styles = [
    'body.indi-mixing > :not(#indi-mix){display:none!important}',
    '#indi-mix{position:fixed;z-index:9999;left:0;top:0;width:100%;height:100%;background:#000;display:flex;flex-wrap:wrap;color:#fff}',
    '#indi-mix .im-tile{position:relative;overflow:hidden;width:50%;height:50%;background:#080d13}',
    '#indi-mix video{display:block;width:100%;height:100%;object-fit:contain;background:#000}',
    '#indi-mix .im-tile::after{content:"";position:absolute;top:0;left:0;right:0;bottom:0;border:.12vw solid #10131a;pointer-events:none}',
    '#indi-mix .im-selected::after{border:.23vw solid #67f4cd}',
    '#indi-mix .im-label{position:absolute;bottom:0;left:0;right:0;display:flex;align-items:center;padding:4vh 1.4vw 2.4vh;background:linear-gradient(transparent,rgba(0,0,0,.92));transition:opacity .2s}',
    '#indi-mix .im-title{overflow:hidden;white-space:nowrap;text-overflow:ellipsis;font-weight:700;font-size:1.42vw}',
    '#indi-mix .im-audio{font-size:1vw;font-weight:700;letter-spacing:.05em;padding:.24vw .53vw;border-radius:.32vw;margin-right:.7vw;color:#071f1a;background:#67f4cd}',
    '#indi-mix .im-state{position:absolute;top:46%;left:50%;width:80%;transform:translate(-50%,-50%);font-size:1.27vw;color:#f5f7fb;text-align:center;line-height:1.42}',
    '#indi-mix .im-error{background:linear-gradient(130deg,#11202e,#090b14)}',
    '#indi-mix .im-guide{position:absolute;top:50%;left:50%;transform:translate(-50%,-50%);display:flex;align-items:center;padding:.73vw 1vw;border-radius:1.2vw;background:rgba(6,13,22,.96);font-size:1.22vw;box-shadow:0 .2vw 1vw #0007}',
    '#indi-mix .im-guide b{margin:0 .68vw 0 1.65vw;color:#67f4cd}',
    '#indi-mix .im-guide b:first-child{margin-left:0}',
    '#indi-mix.im-quiet .im-guide,#indi-mix.im-quiet .im-tile:not(.im-error) .im-label{opacity:0;pointer-events:none}'
  ].join('\n');

  function node(parent, tag, name, value) {
    var el = document.createElement(tag);
    el.className = 'im-' + name;
    if (value) el.textContent = value;
    parent.appendChild(el);
    return el;
  }
  function streamAddress(feed) {
    try {
      var url = new URL(feed.url);
      if (!/^https?:$/.test(url.protocol) || url.username || url.password) return '';
      return url.href;
    } catch (_) { return ''; }
  }
  function requiresSession(feed) {
    return Object.keys(feed.headers || {}).some(function (k) {
      return /^(cookie|authorization|proxy-authorization|x-api-key)$/i.test(k.trim()) && feed.headers[k];
    });
  }
  function open(opts) {
    if (!opts || !Array.isArray(opts.feeds) || opts.feeds.length !== 4 ||
        mix || (window.IndiPlayer && window.IndiPlayer.active())) return false;

    var root = node(document.body, 'div', 'root');
    root.id = 'indi-mix';
    node(root, 'style', 'styles', styles);
    document.body.classList.add('indi-mixing');
    var selected = 0, silent = false, idle, watchdog;
    var tiles = opts.feeds.map(function (input, i) {
      var feed = input || {};
      var tile = node(root, 'div', 'tile');
      var video = node(tile, 'video', 'video');
      video.muted = true;
      // Plain media embed. No canvas reads, added request headers or portal cookies.
      video.playsInline = true;
      var state = node(tile, 'div', 'state', 'Starting channel ' + (i + 1) + '…');
      var label = node(tile, 'div', 'label');
      var badge = node(label, 'span', 'audio');
      node(label, 'span', 'title', feed.title || 'Channel ' + (i + 1));
      tile.onclick = function () { select(i); };
      return { tile:tile, video:video, state:state, badge:badge, feed:feed, failed:false,
        lastTime:0, lastMove:Date.now() };
    });
    var guide = node(root, 'div', 'guide');
    node(guide, 'b', 'key', 'Arrows');
    node(guide, 'span', 'caption', 'Move sound');
    node(guide, 'b', 'key', 'OK');
    var caption = node(guide, 'span', 'caption', 'Mute');
    node(guide, 'b', 'key', 'Back');
    node(guide, 'span', 'caption', 'Exit');

    function select(index) {
      selected = index;
      tiles.forEach(function (slot, i) {
        var focus = i === index;
        slot.tile.classList.toggle('im-selected', focus);
        slot.badge.style.display = focus && !slot.failed ? '' : 'none';
        slot.badge.textContent = silent ? 'MUTED' : 'AUDIO';
        if (!slot.video.muted) slot.video.muted = true;
      });
      if (!silent && !tiles[index].failed) tiles[index].video.muted = false;
      caption.textContent = silent ? 'Unmute' : 'Mute';
      clearTimeout(idle);
      root.classList.remove('im-quiet');
      idle = setTimeout(function () { root.classList.add('im-quiet'); }, 4200);
    }
    function stop(slot) {
      var video = slot.video;
      video.onplaying = video.onwaiting = video.onerror = video.onended = null;
      video.muted = true;
      if (video.hasAttribute('src')) {
        video.pause();
        video.removeAttribute('src');
        video.load();
      }
      video.style.display = 'none';
    }
    function fail(slot, message) {
      if (!mix || mix.root !== root || slot.failed) return;
      slot.failed = true;
      stop(slot);
      slot.tile.classList.add('im-error');
      slot.state.textContent = message;
      if (tiles[selected] === slot) {
        var first = tiles.findIndex(function (it) { return !it.failed; });
        select(first < 0 ? selected : first);
      }
    }
    function start(slot) {
      var url = streamAddress(slot.feed);
      if (requiresSession(slot.feed)) {
        fail(slot, 'This channel requires a portal session. Open it in Live TV.');
        return;
      }
      if (!url) {
        fail(slot, 'No direct video link. Try this channel in Live TV.');
        return;
      }
      var video = slot.video;
      var unsupported = 'Cannot play this feed. Check the stream format, provider access and TV decoder limit.';
      video.onplaying = function () { slot.state.textContent = ''; };
      video.onwaiting = function () { slot.state.textContent = 'Buffering…'; };
      video.onended = function () { fail(slot, 'This stream ended. Check your simultaneous stream allowance.'); };
      video.onerror = function () {
        var code = video.error && video.error.code;
        fail(slot, code === 2 ? 'Stream unavailable. Check the network and subscription limit.' :
          code === 3 ? 'This TV could not decode the feed. It may have reached its decoder limit.' : unsupported);
      };
      try {
        video.src = url;
        var request = video.play();
        if (request && request.catch) request.catch(function () { fail(slot, unsupported); });
      } catch (_) { fail(slot, unsupported); }
    }
    mix = {
      root:root,
      key:function (key, down) {
        if (down === false) return true;
        if (key === 10009 || key === 8 || key === 27 || key === 413) { close(); return true; }
        var index = selected;
        if (key === 37 && index % 2 === 1) index--;
        if (key === 39 && index % 2 === 0) index++;
        if (key === 38 && index > 1) index -= 2;
        if (key === 40 && index < 2) index += 2;
        if (key === 13) silent = !silent;
        select(index);
        return true;
      },
      release:function () {
        clearTimeout(idle);
        clearInterval(watchdog);
        tiles.forEach(stop);
        root.parentNode.removeChild(root);
        document.body.classList.remove('indi-mixing');
        if (opts.onClose) opts.onClose();
      }
    };
    select(0);
    tiles.forEach(start);
    watchdog = setInterval(function () {
      tiles.forEach(function (slot) {
        if (slot.failed) return;
        var now = Date.now();
        if (slot.lastTime !== slot.video.currentTime) {
          slot.lastTime = slot.video.currentTime;
          slot.lastMove = now;
        } else if (now - slot.lastMove > 25000) {
          fail(slot, 'Feed stalled. This TV or subscription may limit simultaneous playback.');
        }
      });
    }, 3000);
    return true;
  }
  function close() {
    if (!mix) return;
    var previous = mix;
    mix = null;
    previous.release();
  }
  window.IndiMix = {
    open:open, close:close,
    active:function () { return !!mix; },
    key:function (code, down) { return mix ? mix.key(code, down) : false; }
  };
  document.addEventListener('visibilitychange', function () { if (document.hidden) close(); });
  window.addEventListener('pagehide', close);
}());
