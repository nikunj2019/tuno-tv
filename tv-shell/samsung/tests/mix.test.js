// Run with: node tests/mix.test.js. No stream access.
const vm = require('node:vm');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const script = fs.readFileSync(__dirname + '/../app/mix.js', 'utf8');
let videos = [], states = [], timers = new Set(), handlers = {}, now = 100, nextTick;
function node(tag) {
  const classes = new Set();
  const el = {
    style: {}, tag, plays:0, currentTime:0, classList: {
      add:k=>classes.add(k), remove:k=>classes.delete(k),
      contains:k=>classes.has(k), toggle:(k,v)=>v ? classes.add(k) : classes.delete(k)
    },
    appendChild(child) {
      if (child.className === 'im-state') states.push(child);
      child.parentNode = this;
    },
    removeChild(child) { child.parentNode = null; },
    removeAttribute(name) { delete this[name]; },
    hasAttribute(name) { return this[name] !== undefined; },
    play() { this.plays++; this.onplaying(); },
    pause() { this.paused=true; },
    load() { this.reset=true; }
  };
  if (tag === 'video') videos.push(el);
  return el;
}
const window = {addEventListener:(event,fn)=>{handlers[event]=fn;}, IndiPlayer:{active:()=>false}};
const document = {body:node('body'), createElement:node, addEventListener:window.addEventListener};
vm.runInNewContext(script, {
  URL, window, document, Date:{now:()=>now},
  setInterval: fn => {nextTick=fn;timers.add(fn);return fn;},
  setTimeout: fn => {timers.add(fn);return fn;},
  clearTimeout: fn => timers.delete(fn), clearInterval: fn => timers.delete(fn)
});
const api = window.IndiMix;
let closed = 0;
const feeds = [1,2,3,4].map(i=>({title:'Feed '+i,url:'https://media.invalid/stream/'+i}));
const opts = {feeds, onClose:()=>{closed++;}};
function key(n) { api.key(n,true);api.key(n,false); }
function audible() { return videos.map(v=>!v.muted); }
assert.equal(api.open({feeds:[]}),false);
window.IndiPlayer.active = ()=>true;
assert.equal(api.open(opts),false);
window.IndiPlayer.active = ()=>false;
assert.ok(api.open(opts));
assert.equal(api.open(opts),false);
assert.ok(document.body.classList.contains('indi-mixing'));
assert.equal(videos.length,4);
assert.ok(videos.every(v=>v.plays===1 && v.crossOrigin===undefined));
assert.deepEqual(audible(),[true,false,false,false]);
key(39);key(40);
assert.deepEqual(audible(),[false,false,false,true]);
key(13);
assert.deepEqual(audible(),[false,false,false,false]);
key(13);
videos[3].error = {code:3};
videos[3].onerror();
assert.match(states[3].textContent,/decode/);
assert.deepEqual(audible(),[true,false,false,false]);
assert.ok(videos[3].paused && videos[3].reset);
now+=26000;
videos[0].currentTime=26;
nextTick();
assert.match(states[1].textContent,/stalled/);
assert.ok(videos.every(v=>v.plays===1));
key(10009);
assert.ok(videos.every(v=>v.muted && v.paused && v.reset && !v.src));
assert.ok(!api.active());
assert.ok(!document.body.classList.contains('indi-mixing'));
assert.equal(timers.size,0);
assert.equal(closed,1);
api.close();
assert.equal(closed,1);
videos=[];states=[];
api.open({feeds:[
  {...feeds[0],headers:{cookie:'redacted'}},
  {...feeds[1],headers:{Authorization:'redacted'}},
  {url:'https://a:b@media.invalid/path'},
  {url:'javascript:alert()'}
]});
assert.ok(videos.every(v=>!v.plays && !v.src));
assert.match(states[0].textContent,/portal session/);
assert.match(states[2].textContent,/direct video/);
handlers.pagehide();
assert.equal(timers.size,0);
assert.ok(!api.active());
console.log('PASS • 4 independent surfaces, one audio, remote control, no retries, failures and cleanup');
