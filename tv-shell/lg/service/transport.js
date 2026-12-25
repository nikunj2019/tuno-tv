// webOS TV 5 and 6 use Node 8.12. Keep the service dependency-free.
'use strict';

const https = require('https');
const dns = require('dns');
const net = require('net');
const URL = require('url').URL;

const MAX_BODY = 1024 * 1024;
const TIMEOUT = 15000;
const MAX_IN_FLIGHT = 6;
const errors = {
  platform: [1, 'This operation is unavailable. Open the installed Indi TV app.'],
  network: [2, 'Cannot reach the portal. Check the portal address and connection.'],
  timeout: [3, 'The portal took too long to respond. Please try again.'],
  size: [4, 'The response was too large. Choose a smaller group.'],
  busy: [5, 'The TV is loading other requests. Please try again shortly.']
};

function failure(kind, status) {
  const error = errors[kind];
  return {returnValue:false, status:status || 0, code:kind === 'busy' ? 'network' : kind,
    errorCode:error[0], errorText:error[1]};
}

// WAM app IDs may carry a space-separated PID. Only the underlying LS2
// *service name* can have a dash/PID suffix, since a different app ID could
// itself end in "-123". Never accept a claimed identity in the payload.
function allowedCaller(message) {
  const id = /^com\.inditv\.player(?: [0-9]+)?$/;
  const ls2 = message.ls2Message;
  if (ls2 && typeof ls2.applicationID === 'function') {
    const app = ls2.applicationID();
    if (app) return typeof app === 'string' && id.test(app);
    if (typeof ls2.senderServiceName === 'function') {
      const service = ls2.senderServiceName();
      if (service) return typeof service === 'string' &&
        (id.test(service) || /^com\.inditv\.player-[0-9]+$/.test(service));
    }
  }
  return typeof message.sender === 'string' && id.test(message.sender);
}

// Portals must resolve to Internet addresses. A restricted DNS answer cannot
// be used to contact the LAN, a loopback listener or a link-local service.
function publicAddress(value) {
  const family = net.isIP(value);
  if (family === 4) {
    const octets = value.split('.').map(Number);
    const a = octets[0], b = octets[1], c = octets[2];
    if (a === 0 || a === 10 || a === 127 || a >= 224) return false;
    if (a === 100 && b >= 64 && b < 128) return false;
    if (a === 169 && b === 254 || a === 172 && b >= 16 && b < 32) return false;
    if (a === 192 && (b === 168 || b === 0 && (c === 0 || c === 2) || b === 88 && c === 99)) return false;
    if (a === 198 && (b === 18 || b === 19 || b === 51 && c === 100)) return false;
    return !(a === 203 && b === 0 && c === 113);
  }
  if (family !== 6 || value.indexOf('%') !== -1) return false;
  const parts = value.split(':');
  const first = parseInt(parts[0],16), second = parseInt(parts[1] || '0',16);
  return first >= 0x2000 && first < 0x3fff && first !== 0x2002 &&
    !(first === 0x2001 && (second < 0x200 || second === 0xdb8));
}

// Resolve for the actual socket. No second lookup after checking the address.
// Preserve the original hostname for SNI and certificate name verification.
function publicLookup(host, options, cb) {
  dns.lookup(host,{all:true,family:options.family || 0},function(err, rows) {
    if (err) return cb(err);
    const candidates = rows.filter(row => publicAddress(row.address));
    if (!candidates.length) return cb(new Error('Unavailable address'));
    if (options.all) return cb(null, candidates);
    const target = candidates[0];
    cb(null,target.address,target.family);
  });
}

// Exact action/argument sets emitted by the bundled portal client.
const commands = {
  handshake: ['stb','token prehash'],
  get_profile: ['stb','hd stb_type auth_second_step num_banks hw_version image_version client_type video_out not_valid_token metrics prehash ver sn'],
  get_genres: ['itv',''],
  get_all_channels: ['itv',''],
  get_categories: ['vod series',''],
  get_ordered_list: ['itv vod series','category genre p sortby search movie_id'],
  get_short_epg: ['itv','ch_id size'],
  create_link: ['itv vod','cmd series forced_storage disable_ad download']
};
const headerNames = ['Cookie','User-Agent','X-User-Agent','Accept','Referer','Cache-Control','Accept-Language','SN','Authorization'];

function optionsFor(data) {
  if (!data || typeof data.url !== 'string' || data.url.length > 16384 ||
      !/^https:\/\//.test(data.url) || /[\x00-\x20\x7f#\\]/.test(data.url)) return null;
  const u = new URL(data.url);
  if (u.username || u.password || !u.hostname || u.port === '0' ||
      !/^\/(?:[\w.-]+\/)*(?:server\/load|portal)\.php$/.test(u.pathname)) return null;
  const host = u.hostname.replace(/^\[|\]$/g,'');
  if (net.isIP(host) ? !publicAddress(host) :
      (!host.includes('.') || /\.(localhost|local|internal|home\.arpa)\.?$/i.test(host))) return null;

  const q = u.searchParams, action = q.get('action');
  if (!Object.prototype.hasOwnProperty.call(commands,action)) return null;
  const command = commands[action];
  if (command[0].split(' ').indexOf(q.get('type')) < 0 || q.get('JsHttpRequest') !== '1-xml') return null;
  const supported = new Set(('type action JsHttpRequest '+command[1]).trim().split(' '));
  for (const name of q.keys()) {
    if (!supported.delete(name)) return null;
  }
  if (action === 'create_link' && !q.get('cmd')) return null;
  if (action === 'get_ordered_list' && !/^[1-9]\d{0,6}$/.test(q.get('p'))) return null;

  const h = data.headers;
  if (!h || typeof h !== 'object' || Array.isArray(h)) return null;
  const headers = {'Accept-Encoding':'identity'};
  for (const field of Object.keys(h)) {
    if (headerNames.indexOf(field) < 0 || typeof h[field] !== 'string' ||
        h[field].length > 4096 || /[^\x20-\x7e]/.test(h[field])) return null;
    headers[field] = h[field];
  }
  if (!/^mac=(?:[\dA-F]{2}:){5}[\dA-F]{2}; stb_lang=en; timezone=[a-z0-9_+.:\/-]{1,96}$/i.test(headers.Cookie)) return null;
  if (headers.Referer !== u.origin + u.pathname.replace(/(?:server\/load|portal)\.php$/, 'c/')) return null;
  if (headers.Authorization && !/^Bearer [\x21-\x7e]+$/.test(headers.Authorization)) return null;
  if (headers.SN && !/^[\w-]{1,64}$/.test(headers.SN)) return null;

  return {hostname:host,port:Number(u.port) || 443,method:'GET',path:u.pathname + u.search,
    headers:headers,lookup:publicLookup,agent:false,rejectUnauthorized:true};
}

// Set an absolute deadline that includes DNS, TCP and TLS. Do not send URLs,
// request headers, raw transport errors or provider error pages back on failure.
function makeHandler(transport, timers) {
  const network = transport || https;
  const clock = timers || {setTimeout:setTimeout, clearTimeout:clearTimeout};
  let pending = 0;
  return function request(message) {
    function send(result) {
      try { message.respond(result); } catch (_) { /* The app already exited. */ }
    }
    let options;
    try {
      if (!allowedCaller(message) || message.isSubscription === true ||
          (message.payload && message.payload.subscribe === true)) return send(failure('platform'));
      options = optionsFor(message.payload);
    } catch (_) { options = null; }
    if (!options) return send(failure('platform'));
    if (pending >= MAX_IN_FLIGHT) return send(failure('busy'));
    pending++;
    let done = false, req, response, timer;
    function finish(value) {
      if (done) return;
      done = true;
      pending--;
      clock.clearTimeout(timer);
      if (!value.returnValue) {
        if (response) response.destroy();
        if (req) req.destroy();
      }
      send(value);
    }
    function failed() { finish(failure('network')); }
    timer = clock.setTimeout(function() { finish(failure('timeout')); },TIMEOUT);
    try {
      req = network.request(options,function(res) {
        if (done) { res.destroy(); return; }
        response = res;
        res.on('error',failed);
        res.on('aborted',failed);
        const status = res.statusCode;
        // Never follow redirects, including same-origin redirects.
        if (status !== 200) return finish(failure('network',status));
        const encoding = res.headers['content-encoding'];
        if (encoding && encoding !== 'identity') return failed();
        if (Number(res.headers['content-length']) > MAX_BODY) return finish(failure('size'));
        const chunks = [];
        let bytes = 0;
        res.on('data',function(chunk) {
          if (done) return;
          bytes += chunk.length;
          if (bytes > MAX_BODY) return finish(failure('size'));
          chunks.push(chunk);
        });
        res.on('end',function() {
          if (done) return;
          if (!res.complete) return failed();
          finish({returnValue:true,status:status,text:Buffer.concat(chunks,bytes).toString('utf8')});
        });
      });
      req.on('error',failed);
      req.end();
    } catch (_) { failed(); }
  };
}

module.exports = {makeHandler:makeHandler, publicAddress:publicAddress};
