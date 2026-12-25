/* A single Samsung AVPlay session, with HTML video for browser development. */
(function () {
  'use strict';

  var current = null;
  function clock(ms) {
    var n = Math.max(0, Math.floor(ms / 1000));
    function two(x) { return x < 10 ? '0' + x : '' + x; }
    return (n >= 3600 ? Math.floor(n / 3600) + ':' : '') +
      two(Math.floor(n / 60) % 60) + ':' + two(n % 60);
  }
  function header(headers, name) {
    var k = Object.keys(headers || {}).find(function (key) { return key.toLowerCase() === name; });
    var value = k && headers[k];
    return value && !/[\r\n]/.test(value) ? String(value) : '';
  }
  function element(parent, tag, name, text) {
    var node = document.createElement(tag);
    node.className = 'ip-' + name;
    if (text) node.textContent = text;
    parent.appendChild(node);
    return node;
  }
  function describeError(code) {
    var value = String(code || '');
    if (/403|401|AUTH|FORBIDDEN|PRIVILEGE/.test(value))
      return 'The provider refused playback. Retry for a fresh link or check your subscription.';
    if (/TIMEOUT|CONNECTION|NETWORK/.test(value))
      return 'The stream did not respond. Check the TV connection or try another title.';
    if (/FORMAT|CODEC|NOT_SUPPORTED|NOTSUPPORT|DECODE/.test(value))
      return 'This TV could not decode the stream. Try a different quality or source.';
    return 'The link may have expired, or this TV may not support the stream.';
  }
  function Session(opts) {
    var self = this;
    var av = window.webapis && window.webapis.avplay;
    var live = !!opts.live, changeable = live && typeof opts.onChannel === 'function';
    var playing = false, ready = false, failed = false, waiting = true, released = false;
    var position = 0, start = 0, end = 0, saved = 0, completed = false;
    var preview = null, seeking = false, heldAt = 0, lastPress = 0, seekDisabled = false;
    var idle, poll, timeout, notice, seekTimer, commitTimer, afterSeek;
    var root = element(document.body, 'div', 'root');
    root.id = 'indi-player';
    var surface = document.createElement(av ? 'object' : 'video');
    surface.className = 'ip-surface';
    if (av) surface.type = 'application/avplayer';
    root.appendChild(surface);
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
      var button = element(controls, 'button', 'command');
      button.type = 'button';
      button.tabIndex = -1;
      element(button, 'b', 'key', key);
      var caption = element(button, 'span', 'caption', label);
      button.onclick = action;
      return { el: button, text: caption };
    }
    var ok = command('OK', '', function () { self.key(13, true); });
    var skip = command('←  →', 'Seek 10s', function () { skipBy(1); commit(); });
    var channel = command('↑  ↓', 'Channels', function () { self.key(38, true); });
    command('Back', 'Exit', function () { self.close('back'); });
    var message = element(root, 'div', 'message');
    message.setAttribute('role', 'status');
    var messageText = element(message, 'span', 'message-text', 'Opening stream…');
    document.body.classList.add('indi-playing');
    document.documentElement.classList.add('indi-playing');

    function active() { return current === self && !released && !failed; }
    function seekable() { return ready && !seekDisabled && end > start; }
    function show() {
      clearTimeout(idle);
      panel.classList.remove('ip-hidden');
      if (ready && playing && !waiting && preview === null && !seeking && !failed)
        idle = setTimeout(function () { panel.classList.add('ip-hidden'); }, 4000);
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
      var liveDelay = Math.max(0, end - target);
      var isLive = live && (!seekable() || liveDelay <= 4000);
      var state = failed ? 'Playback unavailable' : !ready ? 'Connecting' :
        preview !== null ? 'Seeking' : waiting ? 'Buffering' : !playing ? 'Paused' :
        live ? (isLive ? 'Live' : 'Time shift') : 'Now playing';
      status.textContent = state;
      status.classList.toggle('ip-live', !!(isLive && playing && ready && !failed));
      ok.text.textContent = failed ? 'Retry' : live && !seekable() ? 'Info' :
        !ready ? 'Info' : playing ? 'Pause' : 'Play';
      ok.el.style.display = !ready && !failed ? 'none' : '';
      skip.el.style.display = seekable() && !failed ? '' : 'none';
      channel.el.style.display = changeable ? '' : 'none';
      progress.style.display = !failed && ready && (!live || seekable()) ? '' : 'none';
      elapsed.textContent = live ? (isLive ? 'Live' : '−' + clock(liveDelay)) : clock(target);
      total.textContent = live ? 'LIVE' : end ? clock(end) : '–:––';
      var frac = end > start ? (target - start) / (end - start) : 0;
      fill.style.width = Math.max(0, Math.min(100, frac * 100)) + '%';
      track.classList.toggle('ip-scrubbing', preview !== null);
    }
    function save(force) {
      if (live || !opts.onProgress || (!position && !completed) || !end) return;
      if (!force && Date.now() - saved < 5000) return;
      saved = Date.now();
      opts.onProgress(completed ? end : position, end);
    }
    function readTime() {
      if (!active() || !ready || seeking) return;
      try {
        var time = av ? av.getCurrentTime() : surface.currentTime * 1000;
        if (isFinite(time) && time >= 0) position = Math.round(time);
        if (!live) {
          var duration = av ? av.getDuration() : surface.duration * 1000;
          if (isFinite(duration) && duration > 0) end = Math.round(duration);
        } else if (av) {
          var range = av.getStreamingProperty('GET_LIVE_DURATION').split('|');
          start = Number(range[0]) || 0;
          end = Number(range[1]) || 0;
        } else if (surface.seekable.length) {
          var i = surface.seekable.length - 1;
          start = surface.seekable.start(i) * 1000;
          end = surface.seekable.end(i) * 1000;
        }
      } catch (_) {
        // Most linear channels have no DVR window.
        if (live) start = end = 0;
      }
      save(false);
      if (!panel.classList.contains('ip-hidden')) render();
    }
    function buffering(value) {
      if (!active()) return;
      waiting = value;
      clearTimeout(timeout);
      if (value) timeout = setTimeout(function () { fail('TIMEOUT'); }, 30000);
      tell(value ? (ready ? 'Buffering…' : 'Opening stream…') : '');
      render();
      show();
    }
    function release() {
      if (released) return;
      released = true;
      clearInterval(poll);
      [timeout, notice, idle, commitTimer, seekTimer].forEach(function (id) { clearTimeout(id); });
      if (av) {
        try { if (ready) av.stop(); } catch (_) {}
        try { av.close(); } catch (_) {}
      } else {
        surface.pause();
        surface.removeAttribute('src');
        surface.load();
      }
      surface.style.display = 'none';
    }
    function finish(reason, callback, arg) {
      if (current !== self) return;
      // Samsung forbids additional AVPlay operations while seekTo is pending.
      if (seeking) {
        afterSeek = function () { finish(reason, callback, arg); };
        return;
      }
      current = null;
      release();
      root.parentNode.removeChild(root);
      document.documentElement.classList.remove('indi-playing');
      document.body.classList.remove('indi-playing');
      if (!failed) save(true);
      if (callback) callback(arg);
      else if (opts.onClose) opts.onClose(reason);
    }
    this.close = function (reason) { finish(reason || 'back'); };
    this.replace = function (fn) { finish('replace', fn); };
    function fail(code) {
      if (!active()) return;
      if (afterSeek) { seeking = false; afterSeek(); return; }
      failed = true;
      seeking = false;
      save(true);
      release();
      root.classList.add('ip-failed');
      tell(describeError(code));
      render();
      show();
    }
    function ended() {
      if (!active()) return;
      if (live) { fail('CONNECTION'); return; }
      completed = true;
      self.close('ended');
    }
    function commit() {
      clearTimeout(commitTimer);
      heldAt = 0;
      if (!active() || !seekable() || seeking || preview === null) return;
      var target = Math.round(Math.max(start, Math.min(end - 1000, preview)));
      seeking = true;
      show();
      function done(ok) {
        if (!active() || !seeking) return;
        clearTimeout(seekTimer);
        seeking = false;
        if (ok) position = target;
        else {
          seekDisabled = true;
          tell('Seeking is unavailable for this stream.');
        }
        if (afterSeek) { afterSeek(); return; }
        preview = null;
        render();
        show();
      }
      try {
        if (av) {
          seekTimer = setTimeout(function () { fail('TIMEOUT'); }, 20000);
          av.seekTo(target, function () { done(true); }, function () { done(false); });
        } else {
          surface.currentTime = target / 1000;
          done(true);
        }
      } catch (_) { done(false); }
    }
    function skipBy(direction) {
      if (!ready || seeking || failed) return;
      show();
      if (!seekable()) {
        tell(live ? 'No rewind window on this channel.' : 'Seeking is unavailable for this stream.');
        return;
      }
      var now = Date.now();
      if (!heldAt || now - lastPress > 600) heldAt = now;
      lastPress = now;
      var step = now - heldAt > 2200 ? 120000 : now - heldAt > 800 ? 30000 : 10000;
      preview = Math.max(start, Math.min(end - 1000,
        (preview === null ? position : preview) + direction * step));
      render();
      show();
      clearTimeout(commitTimer);
      commitTimer = setTimeout(commit, 550); // Remotes that send no keyup.
    }
    track.onclick = function (event) {
      if (!seekable() || seeking || failed) return;
      var rect = track.getBoundingClientRect();
      preview = start + (event.clientX - rect.left) / rect.width * (end - start);
      commit();
    };
    function pause(value) {
      if (!ready || seeking || failed || value === !playing) return;
      if (live && !seekable()) { show(); tell('This channel is live only.'); return; }
      try {
        if (value) (av || surface).pause();
        else {
          var result = (av || surface).play();
          if (result && result.catch) result.catch(fail);
        }
        playing = !value;
        render();
        show();
      } catch (_) { tell('This stream does not support that control.'); }
    }
    this.key = function (key, down) {
      var isSeek = key === 37 || key === 39 || key === 412 || key === 417;
      if (down === false) {
        if (isSeek) commit();
        return true;
      }
      if (key === 10009 || key === 27 || key === 8 || key === 413) {
        self.close(key === 413 ? 'stop' : 'back');
      } else if (changeable && (key === 38 || key === 40 || key === 427 || key === 428)) {
        finish('channel', opts.onChannel, key === 38 || key === 427 ? 1 : -1);
      } else if (failed) {
        if (key === 13) finish('retry', opts.onRetry || function () { open(opts); });
      } else if (isSeek) skipBy(key === 37 || key === 412 ? -1 : 1);
      else if (key === 13 && live && !seekable()) {
        if (ready && !waiting && !panel.classList.contains('ip-hidden')) panel.classList.add('ip-hidden');
        else show();
      } else if (key === 13 || key === 10252) pause(playing);
      else if (key === 19 || key === 415) pause(key === 19);
      else show();
      return true;
    };
    function started() {
      if (!active() || ready) return;
      ready = playing = true;
      readTime();
      buffering(false);
      poll = setInterval(readTime, 1000);
      var resume = Number(opts.resumeMs);
      if (!live && resume > 0 && resume < end - 5000) {
        preview = resume;
        commit();
      }
    }
    this.start = function () {
      buffering(true);
      if (!/^https?:\/\//i.test(opts.url || '')) { fail('INVALID'); return; }
      try {
        if (av) {
          av.open(opts.url);
          av.setListener({
            onbufferingstart: function () { buffering(true); },
            onbufferingcomplete: function () { if (ready) buffering(false); },
            onerror: fail, onerrormsg: fail,
            onstreamcompleted: ended,
            onresourceconflicted: function () { fail('CONNECTION'); }
          });
          var cookie = header(opts.headers, 'cookie');
          var agent = header(opts.headers, 'user-agent');
          if (cookie) av.setStreamingProperty('COOKIE', cookie);
          if (agent) av.setStreamingProperty('USER_AGENT', agent);
          av.setDisplayRect(0, 0, 1920, 1080);
          av.setDisplayMethod('PLAYER_DISPLAY_MODE_LETTER_BOX');
          av.prepareAsync(function () {
            if (!active()) return;
            try { av.play(); started(); } catch (e) { fail(e.name); }
          }, fail);
        } else {
          surface.onplaying = function () { if (ready) buffering(false); else started(); };
          surface.onwaiting = function () { buffering(true); };
          surface.onerror = function () {
            fail(surface.error && surface.error.code === 4 ? 'FORMAT' : 'NETWORK');
          };
          surface.onended = ended;
          surface.src = opts.url;
          var request = surface.play();
          if (request && request.catch) request.catch(fail);
        }
      } catch (e) { fail(e.name); }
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
