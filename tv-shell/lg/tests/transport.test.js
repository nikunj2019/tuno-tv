// Entirely offline. Exercise the bundled service with synthetic portal responses.
'use strict';
const assert = require('node:assert/strict');
const {test} = require('node:test');
const {EventEmitter} = require('node:events');
const {makeHandler,publicAddress} = require('../service/transport');
const Portal = require('../app/portal');
const app = 'com.inditv.player';
const fakeMac = ['02','00','00','00','00','AD'].join(':');
const host = 'https://provider.example.invalid';
const endpoint = host + '/stalker_portal/server/load.php';
const config = {url:host+'/stalker_portal/c/',mac:fakeMac,sn:'unit-test'};
function payload() {
  return {url:endpoint+'?type=itv&action=get_genres&JsHttpRequest=1-xml',
    headers:{Cookie:'mac='+fakeMac+'; stb_lang=en; timezone=Etc/UTC',
      Referer:host+'/stalker_portal/c/', Authorization:'Bearer fixture-token'}};
}
function harness() {
  const connections = [],timers = new Set();
  const handler = makeHandler({
    request(options,callback) {
      const req = Object.assign(new EventEmitter(),{
        options:options, ended:false, destroyed:false,
        end() { this.ended=true; },
        destroy() { this.destroyed=true; },
        reply(status=200,headers={}) {
          const res = Object.assign(new EventEmitter(),{
            headers:headers, statusCode:status, complete:true, destroyed:false,
            destroy(){this.destroyed=true;},
            finish(value) {
              this.emit('data',Buffer.from(value));
              this.emit('end');
            }
          });
          callback(res);
          return res;
        }
      });
      connections.push(req);
      return req;
    }
  },{
    setTimeout(cb,ms) { assert.equal(ms,15000);timers.add(cb);return cb; },
    clearTimeout(cb) { timers.delete(cb); }
  });
  function run(data=payload(),sender=app) {
    const replies=[];
    handler({sender,payload:data,respond:r=>replies.push(r)});
    return replies;
  }
  return {run,connections,timers,handler};
}

test('service registration and caller allowlist match the installed app',()=>{
  const description = require('../service/services.json');
  const pkg = require('../service/package.json');
  assert.equal(pkg.name,app+'.service');
  assert.equal(description.services[0].name,pkg.name);
  assert.deepEqual(description.services[0].commands.map(c=>[c.name,c.public]),[['request',false]]);
  const h=harness();
  for (const sender of [null,'',app+'.bad',app+'-123',app+' x','other.app']) {
    assert.equal(h.run({...payload(),sender:app},sender)[0].code,'platform');
  }
  assert.equal(h.connections.length,0);
  h.run(payload(),app+' 39103');
  assert.equal(h.connections.length,1);
  h.connections[0].reply().finish('{}');
  assert.equal(h.timers.size,0);
});

test('check LS2 identity before sender, ignore extra client options and reject subscriptions',()=>{
  const h=harness(), replies=[];
  function dispatch(extra) {
    h.handler(Object.assign({sender:app,payload:payload(),respond:r=>replies.push(r)},extra));
  }
  dispatch({payload:undefined});
  dispatch({isSubscription:true});
  dispatch({payload:{...payload(),subscribe:true}});
  dispatch({ls2Message:{applicationID:()=>app+'-123',senderServiceName:()=>app}});
  dispatch({ls2Message:{applicationID:()=>'',senderServiceName:()=>'other.app'}});
  assert.equal(replies.length,5);
  assert.equal(h.connections.length,0);
  dispatch({sender:app+'-321',ls2Message:{applicationID:()=>'',senderServiceName:()=>app+'-321'}});
  dispatch({ls2Message:{applicationID:()=>app+' 1234'},payload:{...payload(),subscribe:false,$activity:{}}});
  assert.equal(h.connections.length,2);
  h.connections.forEach(req=>req.reply().finish('{}'));
  assert.equal(h.timers.size,0);
});

test('reject any other endpoint, operation, header injection, bad referer or malformed cookie',()=>{
  const h=harness();
  const wrong=[
    /^https:/, /server\/load\.php/, /type=itv/, /action=get_genres/, /JsHttpRequest=1-xml/
  ];
  for (const pattern of wrong) {
    const p=payload();p.url=p.url.replace(pattern,'unsupported');
    assert.equal(h.run(p)[0].code,'platform');
  }
  for (const x of ['#bad','&action=get_genres','&cmd=bad']) {
    const p=payload();p.url+=x;
    assert.equal(h.run(p)[0].code,'platform');
  }
  for(const extras of [
    {Host:'other.invalid'},{Authorization:'Bearer token\r\nHost: other.invalid'},
    {Cookie:'mac=none'}, {SN:'Injected value'}, {'Proxy-Authorization':'abc'},
    {Referer:'https://other.invalid/c/'}
  ]) {
    const p=payload();Object.assign(p.headers,extras);
    assert.equal(h.run(p)[0].code,'platform');
  }
  for (const x of ['http://test.invalid','https://name:pw@public.invalid','https://localhost',
    'https://127.0.0.1','https://0x7f000001','https://[::1]','https://[::ffff:c0a8:102]']) {
    const p=payload();p.url=p.url.replace(host,x);p.headers.Referer=p.headers.Referer.replace(host,x);
    assert.equal(h.run(p)[0].code,'platform');
  }
  assert.equal(h.connections.length,0);
  assert.equal(h.timers.size,0);
});

test('block private, special-use and tunneled addresses at socket lookup',()=>{
  for(const address of ['10.1.1.1','100.64.0.1','127.0.0.1','169.254.169.254',
    '172.16.1.1','192.168.0.1','198.18.0.1','203.0.113.1','255.255.255.255','::1',
    '::ffff:127.0.0.1','fe80::1','fc00::1','2001:db8::1','2002:a00:1::','::']) {
    assert.equal(publicAddress(address),false,address);
  }
  for(const address of ['1.1.1.1','2606:4700:4700::1111']) {
    assert.equal(publicAddress(address),true,address);
  }
});

test('send a fixed authenticated GET with TLS verification and return a split UTF-8 response',()=>{
  const h=harness(), result=h.run(), req=h.connections[0];
  assert.equal(req.ended,true);
  assert.equal(req.options.hostname,'provider.example.invalid');
  assert.equal(req.options.method,'GET');
  assert.equal(req.options.rejectUnauthorized,true);
  assert.equal(typeof req.options.lookup,'function');
  assert.equal(req.options.headers.Cookie,payload().headers.Cookie);
  assert.equal(req.options.headers.Authorization,'Bearer fixture-token');
  const res=req.reply();
  const text=JSON.stringify({js:[{name:'తెలుగు'}]});
  const buf=Buffer.from(text);
  for(const byte of buf)res.emit('data',Buffer.from([byte]));
  res.emit('end');
  req.emit('error',new Error('late error'));
  assert.deepEqual(result,[{returnValue:true,text,status:200}]);
  assert.equal(h.timers.size,0);
});

test('preserve HTTP statuses without redirect, cookies, headers or provider error text',()=>{
  const h=harness();
  for(const status of [301,302,307,308,401,403,404,500]){
    const replies=h.run();
    const req=h.connections[h.connections.length-1];
    const res=req.reply(status,{location:'https://outside.invalid/', 'set-cookie':'secret'});
    assert.equal(req.destroyed,true);
    assert.equal(res.destroyed,true);
    assert.equal(replies.length,1);
    assert.equal(replies[0].returnValue,false);
    assert.equal(replies[0].status,status);
    assert.doesNotMatch(JSON.stringify(replies),/secret|outside|fixture|[Mm][Aa][Cc]/);
  }
  assert.equal(h.connections.length,8);
  assert.equal(h.timers.size,0);
});

test('apply absolute deadline, concurrency limit, early and streaming size checks',()=>{
  const h=harness(), waiters=[];
  for(let i=0;i<6;i++)waiters.push(h.run());
  assert.equal(h.run()[0].code,'network');
  assert.equal(h.connections.length,6);
  for(const timer of Array.from(h.timers))timer();
  for(const r of waiters)assert.equal(r[0].code,'timeout');
  h.connections[0].emit('error',new Error('fixture-token'));
  assert.equal(waiters[0].length,1);
  const early=h.run();
  h.connections[6].reply(200,{'content-length':'1048577'});
  assert.equal(early[0].code,'size');
  const late=h.run(), res=h.connections[7].reply();
  res.emit('data',Buffer.alloc(1048576));
  res.emit('data',Buffer.alloc(1));
  assert.equal(late[0].code,'size');
  assert.equal(res.destroyed,true);
  assert.equal(h.timers.size,0);
});

test('drop aborted responses and suppress network exception details',()=>{
  const h=harness(),r1=h.run();
  h.connections[0].emit('error',new Error('fixture-token'));
  const r2=h.run(),response=h.connections[1].reply();
  response.complete=false;
  response.finish('fixture-token');
  const r3=h.run();
  h.connections[2].reply().emit('aborted');
  for(const replies of [r1,r2,r3]){
    assert.equal(replies.length,1);
    assert.equal(replies[0].code,'network');
    assert.doesNotMatch(JSON.stringify(replies),/fixture-token/);
  }
  assert.equal(h.timers.size,0);
});

test('round trip against the shared client including login, categories, guide, search, seasons and stream link',async()=>{
  const h=harness(), actions=[];
  const item={id:123,name:'Test',cmd:'ffmpeg http://localhost/ch/123_?test=1&another=2',category_id:42};
  const replies={
    handshake:{token:'fixture-token',random:'fixed'},get_profile:{status:0},
    get_genres:[{id:42,title:'Example'}],get_categories:[{id:42,title:'Example'}],
    get_ordered_list:{data:[item],total_items:1,max_page_items:14},
    get_short_epg:[{name:'Test show',start_timestamp:100,duration:300}],
    create_link:{cmd:'ffmpeg https://player.example.invalid/video.m3u8'}
  };
  const p=new Portal({...config,request:async(url,headers)=>{
    const outcome=h.run({url,headers});
    assert.equal(outcome.length,0);
    const req=h.connections[h.connections.length-1],u=new URL(url),action=u.searchParams.get('action');
    actions.push(action);
    assert.equal(req.options.path,u.pathname+u.search);
    if(action!=='handshake')assert.equal(req.options.headers.Authorization,'Bearer fixture-token');
    req.reply().finish(JSON.stringify({js:replies[action]}));
    assert.equal(outcome[0].returnValue,true);
    return outcome[0].text;
  }});
  const data=await p.connect();
  assert.equal(data.items.length,1);
  assert.equal((await p.guide(data.items[0]))[0].title,'Test show');
  const movies=await p.listing('vod','42','movie & video');
  assert.equal(movies.items.length,1);
  const shows=await p.listing('series','42');
  const seasons=await p.seasons(shows.items[0]);
  assert.equal(await p.link(seasons[0],'4'),'https://player.example.invalid/video.m3u8');
  assert.deepEqual(actions.slice(0,4),['handshake','get_profile','get_genres','get_ordered_list']);
  assert.equal(h.timers.size,0);
  p.close();
});
