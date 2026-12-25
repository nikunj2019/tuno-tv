// webOS TV 4.x uses Node 0.12.2. Keep this service ES5 and dependency-free.
'use strict';

var https = require('https');
var dns = require('dns');
var net = require('net');
var tls = require('tls');
var crypto = require('crypto');
// The 0.12 HTTPS stack ignores a custom DNS lookup. Pin its socket explicitly.
var legacy = parseInt(process.versions.node, 10) < 8;

// Source-only runs can use Node's built-in trust store. The 4.x package
// ships current public CA certificates to replace its outdated snapshot.
// Node 0.12 needs one certificate per entry. Never accept roots over IPC.
function readRoots() {
  var pem;
  try {
    pem = require('fs').readFileSync(__dirname + '/roots.pem', 'ascii');
  } catch (e) {
    if (e.code === 'ENOENT') return null;
    throw e;
  }
  var certs = pem.match(/-----BEGIN CERTIFICATE-----[a-zA-Z0-9+\/=\r\n]+-----END CERTIFICATE-----/g);
  if (!certs || certs.join('').replace(/\s/g,'') !== pem.replace(/\s/g,'')) {
    throw new Error('Invalid trust bundle');
  }
  return certs;
}
var bundledRoots = legacy ? readRoots() : null;

var MAX_BODY = 1024 * 1024;
var TIMEOUT = 15000;
var MAX_IN_FLIGHT = 6;
var errors = {
  platform: [1, 'This operation is unavailable. Open the installed Indi TV app.'],
  network: [2, 'Cannot reach the portal. Check the portal address and connection.'],
  timeout: [3, 'The portal took too long to respond. Please try again.'],
  size: [4, 'The response was too large. Choose a smaller group.'],
  busy: [5, 'The TV is loading other requests. Please try again shortly.']
};

function failure(kind, status) {
  var error = errors[kind];
  return {returnValue:false, status:status || 0, code:kind === 'busy' ? 'network' : kind,
    errorCode:error[0], errorText:error[1]};
}

// WAM app IDs may carry a space-separated PID. Only the underlying LS2
// *service name* can have a dash/PID suffix, since a different app ID could
// itself end in "-123". Never accept a claimed identity in the payload.
function allowedCaller(message) {
  var id = /^com\.inditv\.player(?: [0-9]+)?$/;
  var ls2 = message.ls2Message;
  if (ls2 && typeof ls2.applicationID === 'function') {
    var app = ls2.applicationID();
    if (app) return typeof app === 'string' && id.test(app);
    if (typeof ls2.senderServiceName === 'function') {
      var service = ls2.senderServiceName();
      if (service) return typeof service === 'string' &&
        (id.test(service) || /^com\.inditv\.player-[0-9]+$/.test(service));
    }
  }
  return typeof message.sender === 'string' && id.test(message.sender);
}

// Portals must resolve to Internet addresses. A restricted DNS answer cannot
// be used to contact the LAN, a loopback listener or a link-local service.
function publicAddress(value) {
  var family = net.isIP(value);
  if (family === 4) {
    var octets = value.split('.').map(Number);
    var a = octets[0], b = octets[1], c = octets[2];
    if (a === 0 || a === 10 || a === 127 || a >= 224) return false;
    if (a === 100 && b >= 64 && b < 128) return false;
    if (a === 169 && b === 254 || a === 172 && b >= 16 && b < 32) return false;
    if (a === 192 && (b === 168 || b === 0 && (c === 0 || c === 2) || b === 88 && c === 99)) return false;
    if (a === 198 && (b === 18 || b === 19 || b === 51 && c === 100)) return false;
    return !(a === 203 && b === 0 && c === 113);
  }
  if (family !== 6 || value.indexOf('%') !== -1) return false;
  var parts = value.split(':');
  var first = parseInt(parts[0],16), second = parseInt(parts[1] || '0',16);
  return first >= 0x2000 && first < 0x3fff && first !== 0x2002 &&
    !(first === 0x2001 && (second < 0x200 || second === 0xdb8));
}

// Resolve for the actual socket. No second lookup after checking the address.
// Preserve the original hostname for SNI and certificate name verification.
function publicLookup(host, options, cb) {
  dns.lookup(host,{all:true,family:options.family || 0},function(err, rows) {
    if (err) return cb(err);
    var candidates = rows.filter(function(row) { return publicAddress(row.address); });
    if (!candidates.length) return cb(new Error('Unavailable address'));
    if (options.all) return cb(null, candidates);
    var target = candidates[0];
    cb(null,target.address,target.family);
  });
}

// Node 0.12 only returns one address. Never pass a domain to its socket
// layer after validation. Keep the virtual host, SNI and certificate check
// tied to the original name, even when a non-default port is used.
function pinLegacy(options, ip) {
  if (!publicAddress(ip)) throw new Error('Unavailable address');
  var host = options.hostname;
  var literal = net.isIP(host);
  var authority = literal === 6 ? '[' + host + ']' : host;
  options.headers.Host = authority + (options.port === 443 ? '' : ':' + options.port);
  options.hostname = ip;
  delete options.lookup;
  options.servername = literal ? '' : host;
  options.checkServerIdentity = function(unused, cert) {
    return tls.checkServerIdentity(host, cert);
  };
  // TLS 1.2 is the newest protocol in Node 0.12. Do not negotiate older TLS.
  options.secureProtocol = 'TLSv1_2_method';
  if (bundledRoots) options.ca = bundledRoots;
  var agent = new https.Agent();
  agent.createConnection = function(connection) {
    // The 0.12 agent derives servername by splitting Host at the first colon,
    // which mishandles IPv6. Set it again on the actual TLS options.
    connection.host = ip;
    connection.servername = options.servername;
    return tls.connect(connection);
  };
  options.agent = agent;
}

// Accept only the canonical HTTPS URL form emitted by the client. Parsing
// a narrow grammar avoids legacy url.parse authority and escaping differences.
function target(url) {
  if (typeof url !== 'string' || url.length > 16384 || /[^\x21-\x7e]|[#\\]/.test(url)) return null;
  var parts = /^https:\/\/((\[[0-9a-fA-F:.]+\]|[a-zA-Z0-9.-]+)(?::([1-9]\d{0,4}))?)(\/(?:[\w.-]+\/)*(?:server\/load|portal)\.php)\?(.+)$/.exec(url);
  if (!parts || Number(parts[3]) > 65535 || /\/\.{1,2}\//.test(parts[4])) return null;
  var host = parts[2].replace(/^\[|\]$/g, '');
  var family = net.isIP(host);
  if ((parts[2].charAt(0) === '[') !== (family === 6)) return null;
  if (family) {
    if (!publicAddress(host)) return null;
  } else {
    // Reject numeric aliases, ambiguous labels and local names outright.
    if (host.length > 253 || host.indexOf('.') < 0 ||
        /\.(?:localhost|local|internal|home\.arpa|[0-9]+|0x[0-9a-f]+)$/i.test(host)) return null;
    var labels = host.split('.');
    for (var i = 0; i < labels.length; i++) {
      if (!/^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/i.test(labels[i])) return null;
    }
  }
  var q = Object.create(null);
  var args = parts[5].split('&');
  for (var j = 0; j < args.length; j++) {
    var eq = args[j].indexOf('=');
    var key = args[j].slice(0,eq);
    if (eq < 1 || !/^[A-Za-z_]+$/.test(key) || key in q) return null;
    q[key] = args[j].slice(eq + 1);
  }
  return {host:host, port:Number(parts[3]) || 443, origin:'https://' + parts[1],
    pathname:parts[4], search:'?' + parts[5], query:q};
}

// Exact action/argument sets emitted by the bundled portal client.
var commands = {
  handshake: ['stb','token prehash'],
  get_profile: ['stb','hd stb_type auth_second_step num_banks hw_version image_version client_type video_out not_valid_token metrics prehash ver sn'],
  get_genres: ['itv',''],
  get_all_channels: ['itv',''],
  get_categories: ['vod series',''],
  get_ordered_list: ['itv vod series','category genre p sortby search movie_id'],
  get_short_epg: ['itv','ch_id size'],
  create_link: ['itv vod','cmd series forced_storage disable_ad download']
};
var headerNames = ['Cookie','User-Agent','X-User-Agent','Accept','Referer','Cache-Control','Accept-Language','SN','Authorization'];

function optionsFor(data) {
  var u = data && target(data.url);
  if (!u) return null;
  var q = u.query, action = q.action;
  if (!Object.prototype.hasOwnProperty.call(commands,action)) return null;
  var command = commands[action];
  if (command[0].split(' ').indexOf(q.type) < 0 || q.JsHttpRequest !== '1-xml') return null;
  var supported = ('type action JsHttpRequest ' + command[1]).trim().split(' ');
  var names = Object.keys(q);
  for (var i = 0; i < names.length; i++) {
    if (supported.indexOf(names[i]) < 0) return null;
  }
  if (action === 'create_link' && !q.cmd) return null;
  if (action === 'get_ordered_list' && !/^[1-9]\d{0,6}$/.test(q.p)) return null;

  var h = data.headers;
  if (!h || typeof h !== 'object' || Array.isArray(h)) return null;
  var headers = {'Accept-Encoding':'identity'};
  var fields = Object.keys(h);
  for (var j = 0; j < fields.length; j++) {
    var field = fields[j];
    if (headerNames.indexOf(field) < 0 || typeof h[field] !== 'string' ||
        h[field].length > 4096 || /[^\x20-\x7e]/.test(h[field])) return null;
    headers[field] = h[field];
  }
  if (!/^mac=(?:[\dA-F]{2}:){5}[\dA-F]{2}; stb_lang=en; timezone=[a-z0-9_+.:\/-]{1,96}$/i.test(headers.Cookie)) return null;
  if (headers.Referer !== u.origin + u.pathname.replace(/(?:server\/load|portal)\.php$/, 'c/')) return null;
  if (headers.Authorization && !/^Bearer [\x21-\x7e]+$/.test(headers.Authorization)) return null;
  if (headers.SN && !/^[\w-]{1,64}$/.test(headers.SN)) return null;

  // Older TV web engines may lack SubtleCrypto. Fill only the designated
  // Stalker protocol field, using the already-validated cookie for this call.
  if (q.prehash === 'device') {
    var mac = headers.Cookie.slice(4,21);
    var prehash = crypto.createHash('sha1').update(mac, 'ascii').digest('hex');
    u.search = '?' + u.search.slice(1).split('&').map(function(pair) {
      return pair === 'prehash=device' ? 'prehash=' + prehash : pair;
    }).join('&');
  }

  return {hostname:u.host,port:u.port,method:'GET',path:u.pathname + u.search,
    headers:headers,lookup:publicLookup,agent:false,rejectUnauthorized:true};
}

// Set an absolute deadline that includes DNS, TCP and TLS. Do not send URLs,
// request headers, raw transport errors or provider error pages back on failure.
function makeHandler(transport, timers) {
  var network = transport || https;
  var clock = timers || {setTimeout:setTimeout, clearTimeout:clearTimeout};
  var pending = 0;
  return function request(message) {
    function send(result) {
      try { message.respond(result); } catch (_) { /* The app already exited. */ }
    }
    var options;
    try {
      if (!allowedCaller(message) || message.isSubscription === true ||
          (message.payload && message.payload.subscribe === true)) return send(failure('platform'));
      options = optionsFor(message.payload);
    } catch (_) { options = null; }
    if (!options) return send(failure('platform'));
    if (pending >= MAX_IN_FLIGHT) return send(failure('busy'));
    pending++;
    var done = false, req, response, timer;
    function finish(value) {
      if (done) return;
      done = true;
      pending--;
      clock.clearTimeout(timer);
      if (!value.returnValue) {
        if (response) response.destroy();
        if (req && typeof req.destroy === 'function') req.destroy();
        else if (req) req.abort();
      }
      send(value);
    }
    function failed() { finish(failure('network')); }
    timer = clock.setTimeout(function() { finish(failure('timeout')); },TIMEOUT);
    function connect(err, ip) {
      if (done) return;
      if (err) return failed();
      try {
        if (legacy) pinLegacy(options, ip);
        req = network.request(options,function(res) {
          if (done) { res.destroy(); return; }
          response = res;
          res.on('error',failed);
          res.on('aborted',failed);
          var status = res.statusCode;
          // Never follow redirects, including same-origin redirects.
          if (status !== 200) return finish(failure('network',status));
          var encoding = res.headers['content-encoding'];
          if (encoding && encoding !== 'identity') return failed();
          if (Number(res.headers['content-length']) > MAX_BODY) return finish(failure('size'));
          var chunks = [];
          var bytes = 0;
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
    }
    try {
      if (!legacy || net.isIP(options.hostname)) connect(null, options.hostname);
      else dns.lookup(options.hostname, connect);
    } catch (_) { failed(); }
  };
}

module.exports = {makeHandler:makeHandler, publicAddress:publicAddress};
