// Run with: node tests/player.test.js. No network or Samsung SDK required.
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const runtime = fs.readFileSync(__dirname + '/../app/player.js', 'utf8');
let calls = [], callback, listener, success, failed, position = 0, duration = 5800000, range = '';
const avplay = {
  open: url => calls.push(['open', url]),
  setListener: methods => { listener = methods; },
  setStreamingProperty: (k, v) => calls.push([k, v]),
  setDisplayRect: (...args) => calls.push(['rect', ...args]),
  setDisplayMethod: v => calls.push(['mode', v]),
  prepareAsync: (done, error) => { success = done; failed = error; },
  play: () => calls.push('play'),
  pause: () => calls.push('pause'),
  stop: () => calls.push('stop'),
  close: () => calls.push('close'),
  getCurrentTime: () => position,
  getDuration: () => duration,
  getStreamingProperty: k => k === 'GET_LIVE_DURATION' ? range : '',
  seekTo: (ms, done, reject) => {
    calls.push(['seek', ms]);
    callback = error => { if (error) reject(); else { position = ms; done(); } };
  }
};
let latest = {}, handlers = {};
function node(tag) {
  const set = new Set();
  return {
    tag, style: {}, classList: {
      add: key => set.add(key), remove: key => set.delete(key), contains: key => set.has(key),
      toggle: (key, yes) => yes ? set.add(key) : set.delete(key)
    },
    appendChild(n) { n.parentNode = this; latest[n.className] = n; },
    removeChild(n) { n.parentNode = null; },
    setAttribute() {}
  };
}
const window = {webapis:{avplay}, addEventListener: (k,f) => { handlers[k] = f; }};
const document = {body:node('body'), documentElement:node('html'), createElement:node, addEventListener:window.addEventListener};
vm.runInNewContext(runtime, {window, document, setTimeout, clearTimeout, setInterval, clearInterval});
const player = window.IndiPlayer;
const title = '<img src="example">', log = [];
const options = {
  url: 'https://media.invalid/stream', title, resumeMs: 95000, live: false,
  headers: {'cookie':'a=b', 'User-Agent':'TV', 'Authorization':'Ignored'},
  onProgress: (a,b) => log.push([a,b]), onClose: reason => log.push(reason)
};
const key = n => { player.key(n,true); player.key(n,false); };
player.open(options);
assert.ok(player.active());
assert.equal(latest['ip-title'].textContent, title);
assert.equal(latest['ip-surface'].type, 'application/avplayer');
assert.deepEqual(calls.slice(1,4), [['COOKIE','a=b'],['USER_AGENT','TV'],['rect',0,0,1920,1080]]);
assert.ok(document.body.classList.contains('indi-playing'));
success();
assert.deepEqual(calls.at(-1), ['seek',95000]);
callback();
assert.equal(latest['ip-time'].textContent, '01:35');
assert.equal(latest['ip-total'].textContent, '1:36:40');
key(13);
assert.equal(calls.at(-1), 'pause');
key(415);
assert.equal(calls.at(-1), 'play');
player.key(39,true);
player.key(39,true);
assert.equal(latest['ip-time'].textContent, '01:55');
assert.equal(calls.at(-1), 'play');
player.key(39,false);
assert.deepEqual(calls.at(-1), ['seek',115000]);
key(10009);
assert.ok(player.active()); // Cannot interrupt native seekTo.
callback();
assert.deepEqual(calls.slice(-2), ['stop','close']);
assert.deepEqual(log.slice(-2), [[115000,duration],'back']);
assert.ok(!document.body.classList.contains('indi-playing'));
assert.ok(!player.active());
assert.equal(player.key(13,true),false);
player.open(options);
const oldReady = success, oldListener = listener;
player.open({...options, live:true, onChannel:dir => log.push(['channel',dir])});
let n = calls.length;
oldReady();
oldListener.onerror('TIMEOUT');
assert.equal(calls.length,n); // Abandoned stream must not start or stop a new one.
success();
assert.equal(calls.at(-1),'play');
key(37);
assert.equal(latest['ip-progress'].style.display,'none');
assert.match(latest['ip-message-text'].textContent,/No rewind/);
key(38);
assert.deepEqual(log.at(-1),['channel',1]);
assert.ok(!player.active());
range = '100000|125000';
player.open({...options, live:true});
success();
assert.equal(latest['ip-time'].textContent,'−00:10');
key(412);
assert.deepEqual(calls.at(-1),['seek',105000]);
callback();
handlers.pagehide();
assert.equal(log.at(-1),'hidden');
player.open({...options, onRetry:() => log.push('retry')});
failed('403: SECRET');
assert.match(latest['ip-message-text'].textContent,/provider/);
assert.ok(!latest['ip-message-text'].textContent.includes('SECRET'));
key(13);
assert.equal(log.at(-1),'retry');
player.open({...options, resumeMs: 0});
success();
key(417);
callback(true);
assert.match(latest['ip-message-text'].textContent,/unavailable/);
listener.onstreamcompleted();
assert.deepEqual(log.slice(-2), [[duration,duration],'ended']);
assert.ok(!player.active());
console.log('PASS • playback lifecycle, VOD controls and resume, DVR, channel switching, errors and stale callbacks');
