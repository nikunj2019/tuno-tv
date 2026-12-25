// Run with node lg/tests/player.test.js. No TV hardware, network, or account.
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const js = fs.readFileSync(__dirname + '/../app/player.js', 'utf8');
const latest = {}, handlers = {}, saved = [], openVideos = new Set();
function node(tag) {
  const classes = new Set();
  return {
    tag, style:{}, classList:{
      add:n=>classes.add(n), remove:n=>classes.delete(n), contains:n=>classes.has(n),
      toggle:(n,b)=>b?classes.add(n):classes.delete(n)
    },
    appendChild(n) { n.parentNode=this; latest[n.className]=n; },
    removeChild(n) { n.parentNode=null; },
    setAttribute(k,v){this[k]=v;},
    removeAttribute(k){delete this[k];},
    getBoundingClientRect(){return {left:10,width:240};},
    currentTime:0, duration:5800, seekable:{length:0}, paused:true, readyState:4,
    play() { this.paused=false; openVideos.add(this); },
    pause() { this.paused=true; if(this.onpause)this.onpause(); },
    load() { openVideos.delete(this); }
  };
}
const window = {addEventListener:(k,f)=>{ handlers[k]=f; }};
const document = {body:node('body'),documentElement:node('html'),createElement:node,addEventListener:window.addEventListener};
vm.runInNewContext(js, {document,window,URL,setTimeout,clearTimeout,setInterval,clearInterval});
const player=window.IndiPlayer;
const press=(key)=>{player.key(key,true);player.key(key,false);};
const opts={
  url:'https://media.invalid/video?token=protected',title:'<script>raw</script>',resumeMs:95000,
  onProgress:(at,end)=>saved.push([at,end]),onClose:reason=>saved.push(reason),
  onChannel:delta=>saved.push(['channel',delta]),onRetry:()=>saved.push('retry')
};
function start(extra){
  player.open({...opts,...extra});
  const v=latest['ip-surface'];
  assert.equal(v.tag,'video');
  assert.equal(v.src,opts.url);
  assert.equal(openVideos.size,1);
  assert.equal(latest['ip-title'].textContent,opts.title);
  return v;
}
let v=start();
v.duration=NaN;
v.onplaying();
assert.equal(v.currentTime,0);
v.duration=5800;
v.ondurationchange();
assert.equal(v.currentTime,95);
assert.equal(latest['ip-time'].textContent,'01:35');
assert.equal(latest['ip-total'].textContent,'1:36:40');
press(13);
assert.ok(v.paused);
press(415);
v.onplaying();
assert.ok(!v.paused);
player.key(39,true);player.key(39,true);
assert.equal(v.currentTime,95);
assert.equal(latest['ip-time'].textContent,'01:55');
player.key(39,false);
assert.equal(v.currentTime,115);
latest['ip-track'].onclick({clientX:130});
assert.equal(v.currentTime,2900);
press(412);
assert.equal(v.currentTime,2890);
v.onwaiting();
assert.equal(latest['ip-status'].textContent,'Buffering');
v.onplaying();
assert.equal(latest['ip-status'].textContent,'Now playing');
press(461);
assert.deepEqual(saved.slice(-2),[[2890000,5800000],'back']);
assert.ok(!v.src && !player.active() && !openVideos.size);
assert.equal(player.key(461,false),false);
const first=start(), stale=first.onplaying;
v=start({live:true});
stale();
assert.equal(latest['ip-status'].textContent,'Connecting');
assert.ok(!first.src);
v.onplaying();
assert.equal(latest['ip-progress'].style.display,'none');
press(37);
assert.match(latest['ip-message-text'].textContent,/No rewind/);
press(19);
assert.equal(v.paused,false);
press(427);
assert.deepEqual(saved.at(-1),['channel',1]);
assert.equal(openVideos.size,0);
v=start({live:true});
v.seekable={length:1,start:()=>100,end:()=>130};
v.currentTime=120;
v.onplaying();
assert.equal(latest['ip-time'].textContent,'−00:10');
press(37);
assert.equal(v.currentTime,110);
press(40);
assert.deepEqual(saved.at(-1),['channel',-1]);
v=start();v.error={code:4,message:'protected'};v.onerror();
assert.ok(!latest['ip-message-text'].textContent.includes('protected'));
assert.equal(openVideos.size,0);
press(13);
assert.equal(saved.at(-1),'retry');
v=start();v.onplaying();v.onended();
assert.deepEqual(saved.slice(-2),[[5800000,5800000],'ended']);
v=start();handlers.pagehide();
assert.equal(saved.at(-1),'hidden');
assert.ok(!player.active()&&!openVideos.size);
player.open({...opts,url:'https://person:private@media.invalid/video'});
assert.ok(!openVideos.size);
assert.equal(latest['ip-status'].textContent,'Playback unavailable');
press(461);
console.log('PASS • webOS HTML playback, resume, pointer seek, remote keys, live/DVR, retry, stale events and decoder cleanup');
