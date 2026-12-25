/* Indi TV • One native webOS video element, remote keys and Magic Remote pointer. */
(function () {
  'use strict';

  var current = null;
  function clock(ms) {
    var n = Math.max(0, Math.floor(ms / 1000));
    function two(x) { return x < 10 ? '0' + x : '' + x; }
    return (n >= 3600 ? Math.floor(n / 3600) + ':' : '') +
      two(Math.floor(n / 60) % 60) + ':' + two(n % 60);
  }
  function element(parent, tag, name, text) {
    var node = document.createElement(tag);
    node.className = 'ip-' + name;
    if (text) node.textContent = text;
    parent.appendChild(node);
    return node;
  }
  function describeError(code) {
    // Never display exception text or stream URLs. They can contain a signed token.
    if (code === 2) return 'The stream stopped responding. Check the connection or try another channel.';
    if (code === 3) return 'This TV could not decode the video. Try a different quality or source.';
    if (code === 4) return 'The stream format or link is unavailable on this TV. Try a different source.';
    return 'Could not start playback. Retry to request a new link from the provider.';
  }
  function Session(opts) {
    var self = this, live = !!opts.live, channels = live && typeof opts.onChannel === 'function';
    var playing = false, ready = false, failed = false, waiting = false, released = false;
    var position = 0, start = 0, end = 0, saved = 0, resume = live ? 0 : Number(opts.resumeMs) || 0;
    var preview = null, heldAt = 0, lastPress = 0, seekDisabled = false;
    var idle, poll, timeout, notice, commitTimer, playVersion = 0;
    var root = element(document.body, 'div', 'root');
    root.id = 'indi-player';
    root.style.background = '#000';
    var surface = element(root, 'video', 'surface');
    surface.setAttribute('playsinline', '');
    surface.preload = 'auto';
    var panel = element(root, 'div', 'panel');
    var status = element(panel, 'div', 'status');
    element(panel, 'div', 'title', opts.title || 'Indi TV');
    if (opts.subtitle) element(panel, 'div', 'subtitle', opts.subtitle);
    var progress = element(panel, 'div', 'progress');
    var elapsed = element(progress, 'span', 'time');
    var track = element(progress, 'div', 'track');
    var fill = element(track, 'div', 'fill');
    element(fill, 'span', 'thumb');
    var total = element(progress, 'span', 'total');
    var controls = element(panel, 'div', 'controls');
    function command(key, label, action) {
      var btn = element(controls, 'button', 'command');
      btn.type = 'button';
      btn.tabIndex = -1;
      element(btn, 'b', 'key', key);
      var caption = element(btn, 'span', 'caption', label);
      btn.onclick = action;
      return { el: btn, text: caption };
    }
    var ok = command('OK', '', function () { self.key(13, true); });
    var left = command('←', 'Back 10s', function () { skip(-1); commit(); });
    var right = command('→', 'Ahead 10s', function () { skip(1); commit(); });
    var up = command('↑', 'Next', function () { self.key(38, true); });
    var down = command('↓', 'Previous', function () { self.key(40, true); });
    command('Back', 'Exit', function () { self.close('back'); });
    var message = element(root, 'div', 'message');
    message.setAttribute('role', 'status');
    var messageText = element(message, 'span', 'message-text');
    document.body.classList.add('indi-playing');
    document.documentElement.classList.add('indi-playing');

    function active() { return current === self && !released && !failed; }
    function canSeek() { return ready && !seekDisabled && end > start; }
    function show() {
      clearTimeout(idle);
      panel.classList.remove('ip-hidden');
      if (ready && playing && !waiting && preview === null && !failed) {
        idle = setTimeout(function () { panel.classList.add('ip-hidden'); }, 4000);
      }
    }
    function tell(text) {
      clearTimeout(notice);
      messageText.textContent = text;
      message.style.display = text ? '' : 'none';
      if (!waiting && !failed && text) {
        notice = setTimeout(function () { message.style.display = 'none'; }, 2700);
      }
    }
    function render() {
      var target = preview === null ? position : preview;
      var delay = Math.max(0, end - target);
      var atLive = live && (!canSeek() || delay <= 4000);
      status.textContent = failed ? 'Playback unavailable' : !ready ? 'Connecting' :
        preview !== null ? 'Seeking' : waiting ? 'Buffering' : !playing ? 'Paused' :
        live ? (atLive ? 'Live' : 'Time shift') : 'Now playing';
      status.classList.toggle('ip-live', !!(atLive && playing && ready && !failed));
      ok.text.textContent = failed ? 'Retry' : live && !canSeek() ? 'Info' :
        !ready ? 'Info' : playing ? 'Pause' : 'Play';
      ok.el.style.display = !ready && !failed ? 'none' : '';
      left.el.style.display = right.el.style.display = canSeek() && !failed ? '' : 'none';
      up.el.style.display = down.el.style.display = channels ? '' : 'none';
      progress.style.display = !failed && ready && (!live || canSeek()) ? '' : 'none';
      elapsed.textContent = live ? (atLive ? 'Live' : '−' + clock(delay)) : clock(target);
      total.textContent = live ? 'LIVE' : end ? clock(end) : '--:--';
      var frac = end > start ? (target - start) / (end - start) : 0;
      fill.style.width = Math.max(0, Math.min(100, frac * 100)) + '%';
      track.classList.toggle('ip-scrubbing', preview !== null);
    }
    function save(force, completed) {
      if (live || !end || !opts.onProgress || (!position && !completed)) return;
      if (!force && Date.now() - saved < 5000) return;
      saved = Date.now();
      opts.onProgress(completed ? end : position, end);
    }
    function readTime() {
      if (!active()) return;
      var time = surface.currentTime * 1000;
      if (isFinite(time) && time >= 0) position = Math.round(time);
      if (live) {
        // A normal live edge is not a useful DVR window. Ranges may disappear.
        start = end = 0;
        try {
          var ranges = surface.seekable, i = ranges.length - 1;
          if (i >= 0) {
            var low = ranges.start(i) * 1000, high = ranges.end(i) * 1000;
            if (isFinite(high) && low >= 0 && high - low >= 10000) {
              start = low;
              end = high;
            }
          }
        } catch (_) {}
      } else {
        var duration = surface.duration * 1000;
        if (isFinite(duration) && duration > 0) end = Math.round(duration);
        // Some TVs report a usable duration only after playback starts.
        if (ready && resume && end) {
          var target = resume;
          resume = 0;
          if (target > 0 && target < end - 5000) {
            preview = target;
            commit();
          }
        }
      }
      if (ready && !surface.seeking) save(false);
      if (!panel.classList.contains('ip-hidden')) render();
    }
    function buffering(value) {
      if (!active() || waiting === value) return;
      waiting = value;
      clearTimeout(timeout);
      if (value) timeout = setTimeout(function () { fail(2); }, 30000);
      tell(value ? (ready ? 'Buffering…' : 'Opening stream…') : '');
      render();
      show();
    }
    function release() {
      if (released) return;
      released = true;
      clearInterval(poll);
      [timeout, notice, idle, commitTimer].forEach(function (id) { clearTimeout(id); });
      surface.onplaying = surface.onpause = surface.onwaiting = surface.onerror = null;
      surface.ondurationchange = surface.onseeked = surface.onended = surface.onclick = null;
      // Free the decoder before resolving a new channel or returning to the catalog.
      try { surface.pause(); } catch (_) {}
      surface.removeAttribute('src');
      try { surface.load(); } catch (_) {}
      surface.style.display = 'none';
    }
    function finish(reason, callback, arg) {
      if (current !== self) return;
      if (!failed && ready && !surface.seeking) readTime();
      current = null;
      release();
      root.parentNode.removeChild(root);
      document.documentElement.classList.remove('indi-playing');
      document.body.classList.remove('indi-playing');
      if (!failed) save(true, reason === 'ended');
      if (callback) callback(arg);
      else if (opts.onClose) opts.onClose(reason);
    }
    this.close = function (reason) { finish(reason || 'back'); };
    this.replace = function (fn) { finish('replace', fn); };
    function fail(code) {
      if (!active()) return;
      failed = true;
      save(true);
      release();
      root.classList.add('ip-failed');
      tell(describeError(code));
      render();
      show();
    }
    function commit() {
      clearTimeout(commitTimer);
      heldAt = 0;
      if (!active() || !canSeek() || preview === null) return;
      var target = Math.max(start, Math.min(end - 1000, preview));
      preview = null;
      try {
        surface.currentTime = target / 1000;
        position = Math.round(target);
      } catch (_) {
        seekDisabled = true;
        tell('Seeking is unavailable for this stream.');
      }
      render();
      show();
    }
    function skip(direction) {
      if (!ready || failed) return;
      show();
      if (preview === null && !surface.seeking) readTime();
      if (!canSeek()) {
        tell(live ? 'No rewind window on this channel.' : 'Seeking is unavailable for this stream.');
        return;
      }
      // webOS supports seeking but not accelerated or reverse playback.
      var now = Date.now();
      if (!heldAt || now - lastPress > 600) heldAt = now;
      lastPress = now;
      var step = now - heldAt > 2200 ? 120000 : now - heldAt > 800 ? 30000 : 10000;
      preview = Math.max(start, Math.min(end - 1000,
        (preview === null ? position : preview) + direction * step));
      render();
      show();
      clearTimeout(commitTimer);
      commitTimer = setTimeout(commit, 550);
    }
    track.onclick = function (event) {
      if (!canSeek() || failed) return;
      var rect = track.getBoundingClientRect();
      if (!rect.width) return;
      preview = start + (event.clientX - rect.left) / rect.width * (end - start);
      commit();
    };
    root.onmousemove = show;
    surface.onclick = show;
    function play() {
      var version = ++playVersion;
      buffering(true);
      var result = surface.play();
      if (result && result.catch) result.catch(function (error) {
        if (version !== playVersion || !active()) return;
        fail(error && error.name === 'NotSupportedError' ? 4 : 0);
      });
    }
    function pause(value) {
      if (!ready || failed || value === !playing) return;
      if (live && !canSeek()) { show(); tell('This channel is live only.'); return; }
      try {
        if (value) {
          playVersion++;
          surface.pause();
          playing = false;
          buffering(false);
        } else play();
        render();
        show();
      } catch (_) { tell('This stream does not support that control.'); }
    }
    this.key = function (key, pressed) {
      var isSeek = key === 37 || key === 39 || key === 412 || key === 417;
      if (pressed === false) {
        if (isSeek) commit();
        return true;
      }
      if (key === 461 || key === 27 || key === 8 || key === 413) {
        self.close(key === 413 ? 'stop' : 'back');
      } else if (channels && (key === 38 || key === 40 || key === 427 || key === 428)) {
        finish('channel', opts.onChannel, key === 38 || key === 427 ? 1 : -1);
      } else if (failed) {
        if (key === 13) finish('retry', opts.onRetry || function () { open(opts); });
      } else if (isSeek) skip(key === 37 || key === 412 ? -1 : 1);
      else if (key === 13 && live && !canSeek()) {
        if (ready && !waiting && !panel.classList.contains('ip-hidden')) panel.classList.add('ip-hidden');
        else show();
      } else if (key === 13 || key === 179) pause(playing);
      else if (key === 19 || key === 415) pause(key === 19);
      else show();
      return true;
    };
    this.start = function () {
      if (!/^https?:\/\//i.test(opts.url || '')) { fail(0); return; }
      try {
        var parsed = new URL(opts.url);
        if (parsed.username || parsed.password) { fail(0); return; }
        surface.onplaying = function () {
          if (!active()) return;
          if (!ready) poll = setInterval(readTime, 1000);
          ready = playing = true;
          readTime();
          buffering(false);
          render();
          show();
        };
        surface.onpause = function () {
          if (!active() || !ready || !surface.paused) return;
          playing = false;
          buffering(false);
          readTime();
          render();
          show();
        };
        surface.onwaiting = function () { if (!surface.paused) buffering(true); };
        surface.ondurationchange = readTime;
        surface.onseeked = function () {
          if (!active()) return;
          readTime();
          if (surface.paused || surface.readyState >= 3) buffering(false);
        };
        surface.onerror = function () { fail(surface.error && surface.error.code); };
        surface.onended = function () {
          if (!active()) return;
          if (live) fail(2); else self.close('ended');
        };
        // Direct source preserves native HLS and progressive format detection.
        // Do not forward API headers, cookies or portal credentials to media hosts.
        surface.src = opts.url;
        play();
      } catch (_) { fail(0); }
    };
  }
  function open(opts) {
    if (current) { current.replace(function () { open(opts); }); return; }
    current = new Session(opts);
    current.start();
  }
  function close(reason) { if (current) current.close(reason); }
  window.IndiPlayer = {
    open: open, close: close,
    active: function () { return !!current; },
    key: function (code, down) { return current ? current.key(code, down) : false; }
  };
  document.addEventListener('visibilitychange', function () { if (document.hidden) close('hidden'); });
  window.addEventListener('pagehide', function () { close('hidden'); });
}());
