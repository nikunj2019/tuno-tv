// Indi TV • Stalker / Ministra client, for a packaged Tizen 5.0+ TV application.
// The application talks directly to the configured portal. No remote relay.
(function (root) {
  'use strict';
  const TEMP = 'wgt-private-tmp';
  const MAX_REPLY = 8 * 1024 * 1024;
  const MAG = 'Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG250';
  const VERSION = 'ImageDescription: 0.2.18-r14-pub-250; ImageDate: Fri Jan 15 15:20:44 EET 2016; PORTAL version: 5.6.0; API Version: JS API version: 328; STB API version: 134; Player Engine version: 0x566';
  const noop = function () {};
  let sequence = 0;
  function fault(code, message) { return Object.assign(new Error(message), {code: code}); }
  function closed() { return fault('closed', 'Portal session closed.'); }
  function expired() { return fault('auth', 'Portal access denied. Check your registered MAC and serial.'); }
  function malformed() { return fault('format', 'The portal returned unexpected data. Check the portal address.'); }
  function tooLarge() { return fault('size', 'This response is too large. Try a smaller group.'); }

  // A widget cannot set the portal's MAC cookie using browser fetch or XHR.
  // Samsung DownloadRequest supports httpHeader.Cookie. Restrict the file to
  // the widget's private temporary storage, with no public download fallback.
  function tvRequest(active, url, headers) {
    return new Promise(function (resolve, reject) {
      const t = root.tizen;
      if (!t || !t.download || !t.DownloadRequest || !t.filesystem || !t.filesystem.openFile) {
        reject(fault('platform', 'Open the installed Samsung TV app to connect to a portal.'));
        return;
      }
      const name = 'indi-' + Date.now() + '-' + (++sequence) + '.json';
      const path = TEMP + '/' + name;
      let id, file, ended = false;
      const timer = setTimeout(function () {
        cancel(fault('timeout', 'The portal took too long to respond. Try again.'));
      }, 16000);
      function remove() {
        try { t.filesystem.deleteFile(path, noop, noop); } catch (_) {}
      }
      function finish(error, value) {
        if (ended) return;
        ended = true;
        clearTimeout(timer);
        active.delete(cancel);
        if (file) { try { file.close(); } catch (_) {} }
        remove();
        if (error) reject(error); else resolve(value);
      }
      function cancel(error) {
        if (ended) return;
        finish(error || closed());
        if (id >= 0) { try { t.download.cancel(id); } catch (_) {} }
      }
      function badFile() { finish(fault('storage', 'The TV could not read the private portal reply.')); }
      function failed(error) {
        if (error && error.name === 'SecurityError') {
          finish(fault('platform', 'The TV denied access to the download or private storage API.'));
        } else {
          finish(fault('network', 'Portal request failed. Check the address, connection and account.'));
        }
      }
      active.add(cancel);
      try {
        const req = new t.DownloadRequest(url, TEMP, name);
        Object.keys(headers).forEach(function (key) { req.httpHeader[key] = headers[key]; });
        id = t.download.start(req, {
          onprogress: function (downloadId, bytes, total) {
            if (bytes > MAX_REPLY || total > MAX_REPLY) cancel(tooLarge());
          },
          onpaused: function () { cancel(fault('network', 'The TV paused the portal request.')); },
          oncanceled: function () { if (ended) remove(); else failed(); },
          onfailed: function (downloadId, error) { failed(error); },
          oncompleted: function () {
            if (ended) { remove(); return; }
            try {
              // Never trust a server-provided filename or open a public path.
              file = t.filesystem.openFile(path, 'r');
              file.readStringNonBlocking(function (text) { finish(null, text); }, badFile);
            } catch (_) { badFile(); }
          }
        });
        if (id < 0) failed();
      } catch (error) { failed(error); }
    });
  }

  function first(row, ...keys) {
    for (const key of keys) {
      const value = row && row[key];
      if (typeof value !== 'number' && typeof value !== 'string') continue;
      const text = String(value).trim();
      if (text && !/^(null|undefined)$/i.test(text)) return text;
    }
    return '';
  }
  function rows(value) {
    const data = Array.isArray(value) ? value : value && value.data;
    if (!Array.isArray(data)) throw malformed();
    return data;
  }
  function hex(bytes) {
    return Array.from(bytes, b => ('0' + b.toString(16)).slice(-2)).join('');
  }
  function parse(text, action) {
    if (typeof text !== 'string') throw malformed();
    if (text.length > MAX_REPLY) throw tooLarge();
    text = text.trim();
    if (/^(?:authorization\s+failed[.!]*(?:\s+[0-9]+)?|(?:access\s+denied|unauthorized(?:\s+request)?|not_valid_token)[.!]*)$/i.test(text)) throw expired();
    let result;
    try { result = JSON.parse(text); } catch (_) { throw malformed(); }
    if (result && Object.prototype.hasOwnProperty.call(result, 'js')) result = result.js;
    if (action === 'get_genres' && (result === false || result === null)) throw expired();
    const reason = typeof result === 'string' ? result : first(result, 'error', 'msg', 'message');
    if (/not_valid_token|invalid token|auth failed|authorization failed|unauthorized|access denied/i.test(reason)) throw expired();
    if (action === 'create_link' && /(?:connection|stream).{0,20}(?:limit|exceed)|too many (?:connections|streams)/i.test(reason)) {
      throw fault('limit', 'The provider declined another stream. Check your connection allowance.');
    }
    if (!result || typeof result !== 'object') throw malformed();
    return result;
  }
  function endpoints(url) {
    let u;
    try { u = new URL(url); } catch (_) {}
    if (!u || u.protocol !== 'https:' || u.username || u.password || u.search || u.hash || /[?#]/.test(url)) {
      throw fault('address', 'Enter an HTTPS portal address without credentials, query or fragment.');
    }
    const base = u.origin + u.pathname.replace(/\/+$/, '').replace(/\/c$/, '');
    if (/\.php$/.test(base)) return [base];
    if (/\/stalker_portal$/.test(base)) return [base + '/server/load.php', base + '/portal.php'];
    return [base + '/portal.php', base + '/server/load.php', base + '/stalker_portal/server/load.php'];
  }
  function queryString(params) {
    // Preserve the command path and existing escapes as in IPTVnator.
    return Object.keys(params).map(function (key) {
      const value = String(params[key]);
      const encoded = key === 'cmd'
        ? value.replace(/[^A-Za-z0-9\-_.~!*()/:?@$,+=\[\]%]+/g, s => encodeURIComponent(s).replace(/'/g, '%27'))
        : encodeURIComponent(value);
      return key + '=' + encoded;
    }).join('&') + '&JsHttpRequest=1-xml';
  }
  function mediaUrl(raw, origin) {
    if (!raw || raw === '-' || raw === '0' || /[\\\x00-\x1f]/.test(raw)) return '';
    try {
      const u = origin ? new URL(raw, origin) : new URL(raw);
      if (!/^https?:$/.test(u.protocol) || u.username || u.password || /^(localhost\.?|127\..*|0\.0\.0\.0|\[::1\])$/i.test(u.hostname)) return '';
      return u.href;
    } catch (_) { return ''; }
  }
  function stream(cmd) { return mediaUrl(cmd.replace(/^(?:ffmpeg|ffrt2?|auto)\s+/i, '').split(/\s+/)[0]); }
  function artwork(row, origin) {
    for (const key of ['cover', 'screenshot_uri', 'logo', 'poster_url', 'movie_image', 'info']) {
      const url = mediaUrl(key === 'info' ? first(row.info, 'movie_image') : first(row, key), origin);
      if (url) return url;
    }
    return '';
  }
  function truth(value) { return /^(1|true|yes)$/i.test(String(value).trim()); }
  function restricted(row, family, title) {
    if (!row || typeof row !== 'object') return true;
    if (/^(disabled|blocked|locked)$/i.test(first(row, 'status'))) return true;
    if (['censored','locked','disabled','blocked','hidden','deleted'].some(k => truth(row[k]) || truth(row['is_' + k]))) return true;
    if (['enabled','is_enabled','available','is_available','active','is_active'].some(k => /^(0|false|no)$/i.test(String(row[k]).trim()))) return true;
    return family && (truth(row.adult) || truth(row.is_adult) || truth(row.adult_content) || Number(row.age_limit) >= 18 ||
      /(?:^|[^a-z0-9])(?:adults?|xxx|porn(?:ography)?|erotic(?:a)?|nsfw|18\s*\+|\+\s*18)(?:$|[^a-z0-9])/i.test(title));
  }

  // An explicitly disabled group stays disabled in 'All', search and history.
  // A provider that genuinely has no categories may still have ungrouped titles.
  function groupIndex(type, input, family, hidden) {
    const visible = new Map(), denied = new Set(), zero = new Set();
    let counted = false;
    for (const row of input) {
      const id = first(row, 'id','category_id','genre_id','tv_genre_id');
      if (!id || id === '*' || denied.has(id)) continue;
      const title = first(row, 'title','name','category_name','genre') || 'Group ' + id;
      if (restricted(row, family, title) || hidden.has(type + '.' + id)) {
        visible.delete(id);
        denied.add(id);
        continue;
      }
      const n = first(row,'count','total_items','items_count','channels_count','movies_count','series_count');
      if (Number(n) > 0) counted = true;
      if (n && Number(n) === 0) zero.add(id);
      visible.set(id, {id, title, type});
    }
    if (counted) zero.forEach(id => visible.delete(id));
    return {
      visible,
      permits: function (id) {
        if (hidden.has(type + '.' + id)) return false;
        if (visible.size === 0 || !id) return denied.size === 0;
        return visible.has(id);
      },
      canList: visible.size > 0 || denied.size === 0,
      filtered: denied.size > 0
    };
  }

  class IndiPortal {
    constructor(config, onStage) {
      this.routes = endpoints(String(config.url || '').trim());
      this.origin = new URL(this.routes[0]).origin + '/';
      this.mac = String(config.mac || '').trim().toUpperCase().replace(/-/g, ':');
      this.sn = String(config.sn || '').trim();
      if (!/^(?:[A-F0-9]{2}:){5}[A-F0-9]{2}$/.test(this.mac)) throw fault('mac', 'Enter six pairs of MAC digits separated by colons.');
      if (!/^[A-Za-z0-9_-]{0,64}$/.test(this.sn)) throw fault('serial', 'Check the registered serial number.');
      let timezone = 'UTC';
      try { timezone = Intl.DateTimeFormat().resolvedOptions().timeZone || timezone; } catch (_) {}
      this.cookie = 'mac=' + this.mac + '; stb_lang=en; timezone=' + timezone;
      this.family = config.family !== false;
      this.hidden = new Set(config.hidden || []);
      this.active = new Set();
      this.catalogs = new Map();
      this.pending = new Map();
      this.stage = typeof onStage === 'function' ? onStage : noop;
      this.request = typeof config.request === 'function' ? config.request : (url, headers) => tvRequest(this.active, url, headers);
      this.closed = false;
      this.token = '';
    }
    check() { if (this.closed) throw closed(); }
    close() {
      this.closed = true;
      this.active.forEach(cancel => cancel());
      this.catalogs.clear();
      this.pending.clear();
      this.token = this.mac = this.sn = this.cookie = '';
    }
    async call(type, action, extra, token) {
      this.check();
      const url = this.endpoint + '?' + queryString(Object.assign({type, action}, extra));
      const headers = {
        Cookie: this.cookie, 'User-Agent': MAG, 'X-User-Agent': MAG, Accept: '*/*',
        Referer: this.endpoint.replace(/(?:server\/load|portal)\.php$/, 'c/'),
        'Cache-Control': 'no-cache', 'Accept-Language': 'en-US,en;q=0.9'
      };
      if (this.sn) headers.SN = this.sn;
      if (token) headers.Authorization = 'Bearer ' + token;
      let text;
      try { text = await this.request(url, headers); }
      catch (error) {
        this.check();
        if (error && (error.status === 401 || error.status === 403)) throw expired();
        if (error && ['platform','network','storage','timeout','size'].includes(error.code)) throw error;
        throw fault('network', 'Cannot reach the portal. Check your network and portal address.');
      }
      this.check();
      return parse(text, action);
    }
    async login() {
      const crypto = root.crypto;
      if (!crypto || !crypto.subtle) throw fault('platform', 'The TV does not support secure portal sign-in.');
      this.stage('Starting a portal session');
      // Legacy protocol field required for interoperability with Ministra.
      const bytes = Uint8Array.from(this.mac, c => c.charCodeAt(0));
      const prehash = hex(new Uint8Array(await crypto.subtle.digest('SHA-1', bytes)));
      const hello = await this.call('stb', 'handshake', {token:'', prehash});
      const token = first(hello, 'token');
      if (!token || /[^\x21-\x7e]/.test(token)) throw expired();
      this.stage('Checking your account');
      const metrics = {mac:this.mac, model:'MAG250', type:'STB', random:first(hello,'random') || hex(crypto.getRandomValues(new Uint8Array(16)))};
      if (this.sn) metrics.sn = this.sn;
      const args = {
        hd:1, stb_type:'MAG250', auth_second_step:0, num_banks:2, hw_version:'1.7-BD-00',
        image_version:218, client_type:'STB', video_out:'hdmi', not_valid_token:Number(hello.not_valid) === 1 ? 1 : 0,
        metrics:JSON.stringify(metrics), prehash, ver:VERSION
      };
      if (this.sn) args.sn = this.sn;
      const profile = await this.call('stb', 'get_profile', args, token);
      if (Array.isArray(profile) || !Object.keys(profile).length) throw malformed();
      if (Number(profile.status) === 2) throw fault('profile', 'Your portal requires a second login. This app supports MAC-based sign-in.');
      if (Number(profile.status || 0) !== 0 || first(profile,'block_msg') || (profile.status == null && first(profile,'msg','error'))) throw expired();
      this.check();
      this.token = token;
    }
    async api(type, action, extra) {
      if (this.refresh) await this.refresh;
      const previous = this.token;
      try { return await this.call(type, action, extra, previous); }
      catch (e) {
        if (e.code !== 'auth') throw e;
        this.check();
        if (this.token === previous && !this.refresh) {
          this.refresh = this.login().then(() => { this.refresh = null; }, err => { this.refresh = null; throw err; });
        }
        if (this.refresh) await this.refresh;
        return this.call(type, action, extra, this.token);
      }
    }
    async connect() {
      this.check();
      let failure;
      for (const route of this.routes) {
        this.endpoint = route;
        this.stage('Finding the portal');
        try {
          // Full Stalker portals need the handshake. Simpler portal.php
          // deployments may serve their permitted lineup with a MAC cookie.
          if (/\/server\/load\.php$/.test(route)) await this.login();
          this.stage('Loading channel groups');
          const groups = await this.categories('itv');
          this.stage('Loading live channels');
          let result;
          try { result = await this.listing('itv'); }
          catch (error) {
            if (error.code !== 'format') throw error;
            result = this.page('itv', await this.api('itv','get_all_channels'), '*', 1);
            result.hasMore = false;
          }
          return Object.assign({groups}, result);
        } catch (err) {
          this.check();
          if (this.token || this.catalogs.has('itv') || !['format','network'].includes(err.code)) throw err;
          if (!failure) failure = err;
        }
      }
      throw failure;
    }
    async categories(type) {
      this.check();
      if (!['itv','vod','series'].includes(type)) throw fault('type','Unknown catalog.');
      if (!this.catalogs.has(type)) {
        if (!this.pending.has(type)) {
          const task = this.api(type, type === 'itv' ? 'get_genres' : 'get_categories').then(reply => {
            this.check();
            this.catalogs.set(type, groupIndex(type, rows(reply), this.family, this.hidden));
          });
          this.pending.set(type, task);
        }
        try { await this.pending.get(type); } finally { this.pending.delete(type); }
      }
      this.check();
      return Array.from(this.catalogs.get(type).visible.values());
    }
    item(type, row, selected) {
      const id = first(row, 'id');
      if (!id) return null;
      const index = this.catalogs.get(type);
      const live = type === 'itv';
      const name = first(row, 'name','title') || 'Untitled';
      let categoryId = live ? first(row,'tv_genre_id','category_id','genre_id') : first(row,'category_id','genre_id','tv_genre_id');
      if (categoryId === '*' || (categoryId === '0' && !index.visible.has('0'))) categoryId = '';
      if (selected !== '*') {
        if (categoryId && categoryId !== selected) return null;
        categoryId = selected;
      }
      if (!index.permits(categoryId)) return null;
      const group = (index.visible.get(categoryId) || {}).title || first(row,'genre','category_name') || (live ? 'Other' : type === 'vod' ? 'Movie' : 'Series');
      if (restricted(row, this.family, name + ' ' + group)) return null;
      const episodes = Array.isArray(row.series) ? row.series.map((entry, i) =>
        typeof entry === 'object' ? first(entry,'episode','number','id') || String(i + 1) : String(entry)).filter(Boolean) : [];
      return {
        id, type, name, categoryId, group, num:first(row,'number'), art:artwork(row,this.origin),
        description:first(row,'description','descr','plot','year'), now:live ? first(row,'cur_playing') : '',
        next:'', cmd:first(row,'cmd'), episodes, data:row
      };
    }
    page(type, reply, categoryId, page) {
      const raw = rows(reply), unique = new Map();
      for (const row of raw) {
        const item = this.item(type, row, categoryId);
        if (item) unique.set(item.id, item);
      }
      const size = Number(reply.max_page_items) || 0;
      const count = Number(reply.total_items);
      let total = Number.isFinite(count) && (count > 0 || !raw.length) ? count : -1;
      const hasMore = raw.length > 0 && raw.length >= size && (total < 0 || page * Math.max(raw.length, size) < total);
      if ((categoryId === '*' && this.catalogs.get(type).filtered) || unique.size < raw.length) total = -1;
      return {items:Array.from(unique.values()), total, hasMore};
    }
    async listing(type, categoryId = '*', query = '', page = 1) {
      if (!Number.isInteger(page) || page < 1) throw fault('page','Select a valid page.');
      await this.categories(type);
      categoryId = categoryId == null || categoryId === '' ? '*' : String(categoryId);
      const index = this.catalogs.get(type);
      if (!index.canList || (categoryId !== '*' && !index.visible.has(categoryId))) return {items:[], total:0, hasMore:false};
      const args = {category:categoryId, p:page};
      if (type === 'itv') Object.assign(args,{genre:categoryId, sortby:'number'});
      if (type === 'vod') args.genre = '0';
      if (query && query.trim()) args.search = query.trim();
      const response = await this.api(type,'get_ordered_list',args);
      return this.page(type, response, categoryId, page);
    }
    permitsCached(item) {
      const index = this.catalogs.get(item.type);
      return !!index && index.permits(item.categoryId) &&
        !restricted(item.data,this.family,item.name + ' ' + item.group);
    }
    async validate(item) {
      await this.categories(item.type);
      if (!this.permitsCached(item)) {
        throw fault('unavailable','This title is no longer available.');
      }
    }
    async seasons(item) {
      await this.validate(item);
      if (item.episodes.length) return [item];
      const response = await this.api(item.type,'get_ordered_list',{category:'*',p:1,sortby:'added',movie_id:item.id});
      return rows(response).map(row => this.item(item.type,row,item.categoryId || '*')).filter(Boolean);
    }
    async guide(item) {
      await this.validate(item);
      function ms(value) { const stamp = Number(value); return stamp > 0 ? stamp * (stamp < 1e10 ? 1000 : 1) : 0; }
      const response = await this.api('itv','get_short_epg',{ch_id:item.id,size:6});
      const programs = rows(response).map(function (row) {
        const start = ms(row.start_timestamp), duration = Number(row.duration);
        let end = ms(row.stop_timestamp);
        if (!end && start && duration > 0 && duration <= 86400) end = start + duration * 1000;
        return {title:first(row,'name','title'), start, end};
      }).filter(p => p.title);
      if (programs.length) {
        item.now = programs[0].title;
        item.next = programs.length > 1 ? programs[1].title : '';
        item.startMs = programs[0].start;
        item.endMs = programs[0].end;
      }
      return programs;
    }
    playbackHeaders(url) {
      const streamUrl = mediaUrl(url);
      if (this.closed || !streamUrl || new URL(streamUrl).origin + '/' !== this.origin) return {};
      // AVPlay only needs the device cookie for a stream on this portal.
      // The session bearer is reserved for the API and never goes to AVPlay.
      return {'User-Agent':MAG, Cookie:this.cookie};
    }
    async link(item, episode = '') {
      await this.validate(item);
      const direct = stream(item.cmd);
      if (!episode && direct && Number(item.data.use_http_tmp_link) === 0 && !truth(item.data.use_load_balancing)) return direct;
      if (!item.cmd) throw fault('stream','No playback address supplied by the portal.');
      const reply = await this.api(item.type === 'itv' ? 'itv' : 'vod', 'create_link',
        {cmd:item.cmd, series:episode, forced_storage:0, disable_ad:0, download:0});
      const url = stream(first(reply,'cmd'));
      if (!url) throw fault('stream','The provider did not return a playable stream.');
      return url;
    }
  }

  root.IndiPortal = IndiPortal;
  if (typeof module !== 'undefined' && module.exports) module.exports = IndiPortal;
})(typeof window !== 'undefined' ? window : globalThis);
