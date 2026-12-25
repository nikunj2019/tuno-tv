// Run with node --test samsung/tests/portal.test.js (Node 20+). No network.
'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const {createHash} = require('node:crypto');
const Portal = require('../app/portal');
const mac = ['02','00','00','00','00','AB'].join(':');
const base = {url:'https://tv.example.invalid/stalker_portal/c/', mac:mac.toLowerCase().replace(/:/g, '-')};
const stream = 'https://edge.example.invalid/live.m3u8?key=test';
const cmd = 'ffmpeg http://localhost/ch/14_?x=a&y=b%20c';
const live = {id:14, number:43, name:'Weather', cmd, tv_genre_id:'2', logo:'/weather.png'};
const catalog = {
  handshake:{token:'sample',random:'nonce',not_valid:1},
  get_profile:{status:'0'},
  get_genres:[{id:'*',title:'All'}, {id:2,title:'Local'}],
  get_categories:[{id:5,title:'Local'}],
  get_ordered_list:{data:[live],total_items:'29',max_page_items:'1'},
  create_link:{cmd:'ffmpeg ' + stream + ' -flags'},
  get_short_epg:[{name:'Weather',start_timestamp:'1700000000',duration:600},{name:'Forecast',start_timestamp:1700000600000,stop_timestamp:'1700000900'}]
};
function client(changes, config) {
  const requests = [], stages = [];
  async function request(url, headers) {
    const u = new URL(url);
    const params = Object.fromEntries(u.searchParams);
    const entry = {url:u, headers, params};
    requests.push(entry);
    let body = Object.assign({}, catalog, changes)[params.action];
    if (typeof body === 'function') body = await body(entry);
    return typeof body === 'string' ? body : JSON.stringify({js:body});
  }
  const portal = new Portal(Object.assign({}, base, {request}, config), s => stages.push(s));
  return {requests, stages, portal};
}

test('normalizes the endpoint, signs in before browsing, and preserves the wire format', async () => {
  const {requests, portal} = client({}, {sn:'TEST1'});
  const page = await portal.connect();
  assert.deepEqual(requests.map(r => r.params.action), ['handshake','get_profile','get_genres','get_ordered_list']);
  assert.equal(requests[0].headers.Authorization, undefined);
  assert.equal(requests[0].params.prehash, createHash('sha1').update(mac).digest('hex'));
  for (const r of requests) {
    assert.equal(r.url.pathname,'/stalker_portal/server/load.php');
    assert.equal(r.params.JsHttpRequest,'1-xml');
    assert.ok(r.headers.Cookie.startsWith('mac=' + mac + ';'));
    assert.equal(r.headers.SN,'TEST1');
    assert.equal(r.headers.Referer,'https://tv.example.invalid/stalker_portal/c/');
    if (r !== requests[0]) assert.equal(r.headers.Authorization,'Bearer sample');
  }
  assert.equal(requests[1].params.not_valid_token,'1');
  assert.equal(requests[1].params.sn,'TEST1');
  assert.deepEqual(JSON.parse(requests[1].params.metrics), {mac,model:'MAG250',type:'STB',random:'nonce',sn:'TEST1'});
  assert.deepEqual(page.groups,[{id:'2',title:'Local',type:'itv'}]);
  assert.equal(page.hasMore,true);
  assert.equal(page.total,29);
  const item = page.items[0];
  assert.equal(item.art,'https://tv.example.invalid/weather.png');
  assert.equal(item.num,'43');
  assert.equal(await portal.link(item),stream);
  assert.equal(requests[4].params.cmd,decodeURIComponent(cmd));
  assert.ok(requests[4].url.search.includes('cmd=ffmpeg%20http://localhost/ch/14_?x=a%26y=b%20c'));
  assert.deepEqual(portal.playbackHeaders(stream),{});
  assert.deepEqual(portal.playbackHeaders('http://tv.example.invalid/a.mp4'),{});
  assert.deepEqual(portal.playbackHeaders('https://tv.example.invalid:8081/a.mp4'),{});
  const inside = portal.playbackHeaders('https://tv.example.invalid/channel');
  assert.equal(inside.Authorization,undefined);
  assert.equal(inside.Cookie,requests[0].headers.Cookie);
  assert.deepEqual(await portal.guide(item),[
    {title:'Weather',start:1700000000000,end:1700000600000},
    {title:'Forecast',start:1700000600000,end:1700000900000}
  ]);
  assert.equal(item.next,'Forecast');
  portal.close();
  assert.deepEqual(portal.playbackHeaders('https://tv.example.invalid/channel'),{});
  await assert.rejects(portal.listing('itv'),{code:'closed'});
});
test('requires an explicit MAC and a trustworthy portal URL', () => {
  for (const url of ['https://name:pass@host.invalid', 'https://host.invalid/#x','file:///tmp','http://host.invalid','bad url','https://host.invalid?key=1']) {
    assert.throws(() => client({}, {url}),{code:'address'});
  }
  assert.throws(() => client({}, {mac:''}),{code:'mac'});
  assert.throws(() => client({}, {sn:'injected\nHeader: value'}),{code:'serial'});
});
test('rejects a denied profile, a second login or an empty token before browsing', async () => {
  for (const [changes,code] of [[{get_profile:{status:1}},'auth'],[{get_profile:{status:2}},'profile'],[{handshake:{token:''}},'auth']]) {
    const {portal,requests} = client(changes);
    await assert.rejects(portal.connect(),{code});
    assert.ok(!requests.some(r => r.params.action === 'get_genres'));
  }
});
test('uses a permitted MAC-only catalog and tolerates legitimately absent groups', async () => {
  const {portal,requests} = client({get_genres:[]},{url:'https://tv.example.invalid/c/'});
  const result = await portal.connect();
  assert.equal(requests[0].url.pathname,'/portal.php');
  assert.deepEqual(requests.map(r => r.params.action),['get_genres','get_ordered_list']);
  assert.equal(result.groups.length,0);
  assert.equal(result.items.length,1);
});
test('enforces provider restrictions and local hidden groups on All, scoped and search requests', async () => {
  const {portal,requests} = client({
    get_genres:[{id:'*'}, {id:1,title:'Closed'}, {id:1,is_disabled:1}, {id:2,title:'Same'}, {id:3,title:'Same'}, {id:4,title:'Hidden'}, {id:5,title:'Off',active:false}, {id:6,adult:1}],
    get_ordered_list:{data:[{id:11,tv_genre_id:1},live,{id:12}, {id:15,tv_genre_id:2,locked:'yes'}, {id:16,tv_genre_id:4}, {id:17,tv_genre_id:6}]}
  },{hidden:['itv.4']});
  const result = await portal.connect();
  assert.deepEqual(result.groups.map(g => g.id),['2','3']);
  assert.deepEqual(result.items.map(i => i.id),['14']);
  const n = requests.length;
  assert.deepEqual((await portal.listing('itv','1','test')).items,[]);
  assert.equal(requests.length,n);
  assert.deepEqual((await portal.listing('itv','*','test')).items.map(i => i.id),['14']);
  await assert.rejects(portal.link({...result.items[0],categoryId:'1'}),{code:'unavailable'});
});
test('a provider disabling every group must not expose an unfiltered fallback', async () => {
  const {portal,requests} = client({get_genres:[{id:'3',blocked:1}]});
  assert.deepEqual(await portal.connect(),{items:[],groups:[],total:0,hasMore:false});
  assert.ok(!requests.some(r => r.params.action === 'get_ordered_list'));
});
test('scoped VOD and series searches, pagination, artwork and episode links', async () => {
  const {portal,requests} = client({get_ordered_list:({params}) => {
    if (params.type === 'itv') return catalog.get_ordered_list;
    if (params.movie_id) return [{id:'season2',name:'Season 2',series:[1,2],cmd:'ffmpeg /media/season2'}];
    return {total_items:2,max_page_items:1,data:[{id:'s',name:'Title',category_id:0,cover:'javascript:bad',info:{movie_image:'/cover.jpg'}}]};
  }});
  await portal.connect();
  const result = await portal.listing('vod','5','ऐ & test',2);
  assert.equal(result.hasMore,false);
  assert.equal(result.total,2);
  assert.equal(result.items[0].categoryId,'5');
  assert.equal(result.items[0].art,'https://tv.example.invalid/cover.jpg');
  assert.equal(requests.at(-1).params.p,'2');
  assert.equal(requests.at(-1).params.search,'ऐ & test');
  const series = await portal.listing('series','5','Title');
  const seasons = await portal.seasons(series.items[0]);
  assert.deepEqual(seasons[0].episodes,['1','2']);
  assert.equal(seasons[0].categoryId,'5');
  assert.equal(await portal.link(seasons[0],'2'),stream);
  assert.equal(requests.at(-1).params.type,'vod');
  assert.equal(requests.at(-1).params.series,'2');
  assert.equal(requests.at(-1).params.cmd,'ffmpeg /media/season2');
});
test('refreshes one expired session, even with simultaneous catalog requests', async () => {
  let counter = 0;
  const {portal,requests} = client({
    handshake:() => ({token:'token' + (++counter)}),
    get_categories:({headers}) => headers.Authorization === 'Bearer token1' ? 'Authorization failed. 1' : catalog.get_categories
  });
  await portal.connect();
  await Promise.all(['vod','vod','series'].map(t => portal.categories(t)));
  assert.equal(counter,2);
  assert.equal(requests.filter(r => r.params.action === 'get_categories').length,4);
});
test('a refused stream is never replaced by a direct URL', async () => {
  const {portal} = client({get_ordered_list:[{...live,cmd:stream}],create_link:{error:'Connection limit exceeded'}});
  const page = await portal.connect();
  await assert.rejects(portal.link(page.items[0]),{code:'limit'});
});
test('native download transport keeps requests in private temporary storage and deletes after reading', async t => {
  const calls = [], files = new Map();
  global.tizen = {
    DownloadRequest:class {
      constructor(url, dir, name) {
        this.url = url;
        this.dir = dir;
        this.path = dir + '/' + name;
        this.httpHeader = {};
      }
    },
    download:{start(req, listener){
      const action = new URL(req.url).searchParams.get('action');
      calls.push(req);
      files.set(req.path,JSON.stringify({js:catalog[action]}));
      queueMicrotask(() => listener.oncompleted(1, '/untrusted/path'));
      return 1;
    }},
    filesystem:{
      openFile(path) {
        return {readStringNonBlocking(done) { done(files.get(path)); },close(){}};
      },
      deleteFile(path) { files.delete(path); }
    }
  };
  t.after(() => { delete global.tizen; });
  const portal = new Portal(base);
  const page = await portal.connect();
  assert.equal(page.items.length,1);
  assert.equal(calls.length,4);
  assert.equal(files.size,0);
  assert.ok(calls.every(r => r.dir === 'wgt-private-tmp' && r.httpHeader.Cookie.includes(mac)));
  let cancelled = false;
  global.tizen.download.start = () => 123;
  global.tizen.download.cancel = id => { cancelled = id === 123; };
  const pending = portal.categories('vod');
  portal.close();
  await assert.rejects(pending,{code:'closed'});
  assert.ok(cancelled);
});
