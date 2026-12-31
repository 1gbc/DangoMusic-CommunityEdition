#!/usr/bin/env node
'use strict';

// DangoMusic Qishui helper. Node 14+; uses only Node built-ins plus the mssdk
// bdms.node shipped with the official Windows Soda Music client for request signing.
// All state stays on 127.0.0.1; the Kotlin side receives a random access token.

const http = require('http');
const https = require('https');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const childProcess = require('child_process');
const { URL } = require('url');

const VERSION = '1.0.0';
const TOKEN = process.env.QISHUI_HELPER_TOKEN || '';
const CACHE_DIR = path.resolve(process.env.QISHUI_CACHE_DIR || path.join(__dirname, 'cache'));
const ACCOUNTS_DIR = process.env.QISHUI_ACCOUNTS_DIR || '';
const READY_PREFIX = 'QISHUI_HELPER_READY';
const DEFAULT_QUALITY = process.env.QISHUI_PREFERRED_QUALITY || 'hi_res';
let PORT = 0;

fs.mkdirSync(CACHE_DIR, { recursive: true });

function log() {
  console.error.apply(console, ['[qishui-helper]'].concat(Array.from(arguments)));
}

function fail(message) {
  throw new Error(message);
}

function safeUnlink(p) {
  try { fs.unlinkSync(p); } catch (_) { /* already gone */ }
}

function asObject(value) {
  if (value && typeof value === 'object' && !Array.isArray(value)) return value;
  if (typeof value === 'string' && value.trim()) {
    try { return JSON.parse(value); } catch (_) { /* ignore */ }
  }
  return {};
}

const state = {
  bdms: null,
  bdmsPath: '',
  cookie: null,
  cookieLoadedAt: 0,
  cookieError: '',
  device: null,
  trackCache: new Map(),
  inflight: new Map(),
};

function loadDevice() {
  if (state.device) return state.device;
  const file = path.join(CACHE_DIR, 'device.json');
  try {
    const saved = JSON.parse(fs.readFileSync(file, 'utf8'));
    if (/^\d{16}$/.test(saved.deviceId) && /^\d{1,22}$/.test(String(saved.iid))) {
      state.device = saved;
      return saved;
    }
  } catch (_) { /* create a new stable identity below */ }
  const now = Date.now();
  const dev = {
    deviceId: ('738' + String(now)).slice(-16),
    iid: String(now + 4242),
  };
  const tmp = file + '.tmp-' + process.pid;
  fs.writeFileSync(tmp, JSON.stringify(dev));
  try { fs.renameSync(tmp, file); } catch (_) { safeUnlink(tmp); }
  state.device = dev;
  return dev;
}

function candidateClientRoots() {
  const roots = [];
  const add = (p) => { if (p) roots.push(p); };
  if (process.env.QISHUI_CLIENT_DIR) add(process.env.QISHUI_CLIENT_DIR);
  if (process.env.LOCALAPPDATA) {
    add(path.join(process.env.LOCALAPPDATA, 'Programs', 'Soda Music'));
    add(path.join(process.env.LOCALAPPDATA, 'SodaMusic'));
  }
  if (process.env.ProgramFiles) add(path.join(process.env.ProgramFiles, 'Soda Music'));
  if (process.env['ProgramFiles(x86)']) add(path.join(process.env['ProgramFiles(x86)'], 'Soda Music'));
  add('C:\\Program Files\\Soda Music');
  add('C:\\Program Files (x86)\\Soda Music');
  for (const drive of ['C', 'D', 'E', 'F', 'G', 'H']) {
    add(drive + ':\\Soda Music');
    add(drive + ':\\SodaMusic');
    add(drive + ':\\Program Files\\Soda Music');
    add(drive + ':\\Program Files (x86)\\Soda Music');
  }
  return roots;
}

function bdmsInside(root) {
  if (!root) return '';
  const direct = [
    path.join(root, 'bdms.node'),
    path.join(root, 'resources', 'app.asar.unpacked', 'bdms.node'),
  ];
  for (const candidate of direct) {
    try { if (fs.statSync(candidate).isFile()) return candidate; } catch (_) { /* keep looking */ }
  }
  let entries = [];
  try { entries = fs.readdirSync(root, { withFileTypes: true }); } catch (_) { return ''; }
  const versions = entries
    .filter((entry) => entry.isDirectory() && /^\d+(\.\d+)+$/.test(entry.name))
    .map((entry) => entry.name)
    .sort((a, b) => b.localeCompare(a, undefined, { numeric: true }));
  for (const version of versions) {
    const candidate = path.join(root, version, 'resources', 'app.asar.unpacked', 'bdms.node');
    try { if (fs.statSync(candidate).isFile()) return candidate; } catch (_) { /* next */ }
  }
  return '';
}

function findBdmsPath() {
  const explicit = process.env.QISHUI_BDMS_PATH;
  if (explicit) {
    try {
      if (fs.statSync(explicit).isFile()) return explicit;
    } catch (_) { /* fall through */ }
    const fromDir = bdmsInside(explicit);
    if (fromDir) return fromDir;
  }
  for (const root of candidateClientRoots()) {
    const found = bdmsInside(root);
    if (found) return found;
  }
  return '';
}

function ensureBdms() {
  if (state.bdms) return state.bdms;
  const found = findBdmsPath();
  if (!found) {
    fail('未找到汽水音乐客户端的签名模块 bdms.node。请安装官方汽水音乐 Windows 客户端，或设置 QISHUI_BDMS_PATH 指向它。');
  }
  let mod;
  try {
    mod = require(found);
  } catch (e) {
    fail('无法加载汽水音乐签名模块（' + (e && e.message ? e.message : e) + '）。需要 Node.js 14 或更新版本。');
  }
  if (!mod || typeof mod.generateHttpSignatureHeaders !== 'function') {
    fail('汽水音乐签名模块版本不受支持：缺少 generateHttpSignatureHeaders。');
  }
  const dev = loadDevice();
  try { mod.init({ deviceId: dev.deviceId }); } catch (e) {
    fail('初始化汽水音乐签名模块失败：' + (e && e.message ? e.message : e));
  }
  state.bdms = mod;
  state.bdmsPath = found;
  log('bdms loaded:', found);
  return mod;
}

function pythonCookieCommand(executable, args, dbPath) {
  const script = [
    'import sqlite3,sys',
    'con=sqlite3.connect("file:"+sys.argv[1]+"?mode=ro",uri=True)',
    'rows=con.execute("select host_key,name,value from cookies where host_key like ?",("%qishui.com",)).fetchall()',
    'print("; ".join(n+"="+v for h,n,v in rows if v and (h.endswith(".qishui.com") or h=="qishui.com")))',
  ].join('\n');
  return childProcess.execFileSync(executable, (args || []).concat(['-c', script, dbPath]), {
    encoding: 'utf8', timeout: 15000, windowsHide: true,
  }).trim();
}

function cookieFromSqlite(dbPath) {
  try {
    const out = childProcess.execFileSync('sqlite3', [dbPath,
      "select host_key||'|'||name||'|'||value from cookies where host_key like '%qishui.com'"],
      { encoding: 'utf8', timeout: 5000, windowsHide: true }).trim();
    if (out) {
      return out.split(/\r?\n/).map((line) => {
        const i = line.indexOf('|');
        const j = line.indexOf('|', i + 1);
        return line.slice(j + 1) ? line.slice(i + 1, j) + '=' + line.slice(j + 1) : '';
      }).filter(Boolean).join('; ');
    }
  } catch (_) { /* try python next */ }
  for (const attempt of [['python', []], ['py', ['-3']]]) {
    try {
      const out = pythonCookieCommand(attempt[0], attempt[1], dbPath);
      if (out) return out;
    } catch (_) { /* next */ }
  }
  return '';
}

function readCookieFromCandidate() {
  if (process.env.QISHUI_COOKIE) return process.env.QISHUI_COOKIE.trim();
  const files = [];
  if (process.env.QISHUI_COOKIE_FILE) files.push(process.env.QISHUI_COOKIE_FILE);
  if (ACCOUNTS_DIR) files.push(path.join(ACCOUNTS_DIR, 'qishui_cookie.txt'));
  for (const file of files) {
    try {
      if (!fs.statSync(file).isFile()) continue;
      const fd = fs.openSync(file, 'r');
      const head = Buffer.alloc(16);
      fs.readSync(fd, head, 0, 16, 0);
      fs.closeSync(fd);
      if (head.toString('latin1') === 'SQLite format 3\u0000') {
        const fromDb = cookieFromSqlite(file);
        if (fromDb) return fromDb;
      } else {
        const text = fs.readFileSync(file, 'utf8').trim();
        if (text) return text;
      }
    } catch (e) {
      log('cookie file read failed:', e.message);
    }
  }
  const appData = process.env.APPDATA || path.join(process.env.USERPROFILE || '', 'AppData', 'Roaming');
  const db = path.join(appData, 'SodaMusic', 'Network', 'Cookies');
  try { if (fs.statSync(db).isFile()) return cookieFromSqlite(db); } catch (_) { /* not installed */ }
  return '';
}

function getCookie() {
  const now = Date.now();
  if (state.cookie !== null && now - state.cookieLoadedAt < 10000) return state.cookie;
  try {
    state.cookie = readCookieFromCandidate();
    state.cookieError = state.cookie ? '' : '没有找到汽水音乐登录会话。请先登录本机官方汽水音乐客户端。';
  } catch (e) {
    state.cookie = '';
    state.cookieError = e && e.message ? e.message : String(e);
  }
  state.cookieLoadedAt = now;
  return state.cookie;
}

function pcParams(extra) {
  const dev = loadDevice();
  const values = Object.assign({
    aid: '386088', app_name: 'luna_pc', region: 'cn', geo_region: 'cn',
    os_region: 'cn', sim_region: '', device_id: dev.deviceId, cdid: '', iid: dev.iid,
    version_name: '3.7.0', version_code: '30070000', channel: 'official',
    build_mode: 'master', network_carrier: '', ac: 'wifi', tz_name: 'Asia/Shanghai',
    resolution: '', device_platform: 'windows', device_type: 'Windows',
    os_version: 'Windows 11', fp: dev.deviceId,
  }, extra || {});
  return new URLSearchParams(values);
}

function signedHeaders(url, headers) {
  const mod = ensureBdms();
  const lines = Object.keys(headers).map((key) => key + '\r\n' + headers[key]).join('\r\n');
  let raw;
  try {
    raw = mod.generateHttpSignatureHeaders(url, lines) || '';
  } catch (e) {
    fail('汽水音乐请求签名失败：' + (e && e.message ? e.message : e));
  }
  if (raw && typeof raw === 'object') return Object.assign({}, headers, raw);
  const fields = String(raw).split('\r\n').filter((x) => x.trim());
  const signed = {};
  for (let i = 0; i + 1 < fields.length; i += 2) signed[fields[i]] = fields[i + 1];
  if (!signed['X-Helios'] || !signed['X-Medusa']) fail('汽水音乐请求签名缺少必要字段。');
  return Object.assign({}, headers, signed);
}

function httpRequest(urlString, options) {
  const opts = options || {};
  return new Promise((resolve, reject) => {
    let u;
    try { u = new URL(urlString); } catch (e) { reject(e); return; }
    if (u.protocol !== 'https:' && u.protocol !== 'http:') {
      reject(new Error('unsupported protocol'));
      return;
    }
    const lib = u.protocol === 'https:' ? https : http;
    const req = lib.request(u, { method: opts.method || 'GET', headers: opts.headers || {} }, (res) => {
      const chunks = [];
      let size = 0;
      const limit = opts.maxBytes || (64 * 1024 * 1024);
      res.on('data', (chunk) => {
        size += chunk.length;
        if (size > limit) {
          req.destroy(new Error('response too large'));
          return;
        }
        chunks.push(chunk);
      });
      res.on('end', () => resolve({ status: res.statusCode, headers: res.headers, body: Buffer.concat(chunks) }));
      res.on('error', reject);
    });
    req.setTimeout(opts.timeoutMs || 30000, () => req.destroy(new Error('request timeout')));
    req.on('error', reject);
    if (opts.body) req.write(opts.body);
    req.end();
  });
}

function apiError(j) {
  if (j && typeof j.status_code === 'number' && j.status_code !== 0) {
    const message = j.status_info && (j.status_info.status_msg || j.status_info.message);
    return '汽水音乐接口返回错误 ' + j.status_code + (message ? '：' + message : '');
  }
  return '';
}

function parseApiJson(body) {
  if (!body || !body.length) {
    fail('汽水音乐返回了空响应。可能是登录会话已失效或当前账号无权访问该内容。');
  }
  let j;
  try { j = JSON.parse(body.toString('utf8')); } catch (_) { fail('汽水音乐返回了无法解析的数据。'); }
  const err = apiError(j);
  if (err) fail(err);
  return j;
}

async function apiGet(route, params, searchStyle) {
  const url = 'https://api.qishui.com' + route + '?' + params.toString();
  const cookie = getCookie();
  const headers = {
    'User-Agent': searchStyle ? 'LunaPC/3.7.0(452316191)' : 'LunaPC/3.8.0(467160162)',
    'Accept': 'application/json',
    'Accept-Encoding': 'identity',
    'x-luna-background-type': 'foreground',
    'x-luna-is-background-req': '0',
    'x-luna-is-local-user': '0',
  };
  if (cookie) headers['Cookie'] = cookie;
  const signed = signedHeaders(url, headers);
  let res;
  try { res = await httpRequest(url, { method: 'GET', headers: signed, timeoutMs: 30000 }); } catch (e) {
    fail('汽水音乐网络请求失败：' + (e && e.message ? e.message : e));
  }
  if (res.status !== 200) fail('汽水音乐接口 HTTP ' + res.status + '（' + route + '）');
  return parseApiJson(res.body);
}

function buildCover(image) {
  if (!image || typeof image !== 'object') return '';
  const uri = String(image.uri || '').trim();
  const prefix = String(image.template_prefix || '').trim();
  if (uri && prefix) return 'https://p3-luna.douyinpic.com/img/' + uri + '~' + prefix + '-resize:960:960.png';
  const urls = Array.isArray(image.urls) ? image.urls.map((x) => String(x || '')) : [];
  if (uri && urls.length && urls[0]) return urls[0].replace(/\/$/, '') + '/' + uri.replace(/^\//, '');
  return urls.find((x) => x && !x.endsWith('/')) || '';
}

function normalizeTrack(track) {
  if (!track || typeof track !== 'object') return null;
  const id = String(track.id || '').trim();
  if (!/^\d{1,25}$/.test(id)) return null;
  const artists = Array.isArray(track.artists) ? track.artists : [];
  const album = track.album && typeof track.album === 'object' ? track.album : {};
  return {
    id,
    name: String(track.name || track.title || ''),
    artists: artists.map((a) => String((a && a.name) || '')).filter(Boolean),
    artistIds: artists.map((a) => String((a && a.id) || '')),
    durationMs: Number(track.duration) || 0,
    coverUrl: buildCover(album.url_cover || album.urlCover),
    albumId: String(album.id || ''),
    albumName: String(album.name || ''),
  };
}

function normalizePlaylist(p) {
  if (!p || typeof p !== 'object') return null;
  const id = String(p.id || '').trim();
  if (!/^\d{1,25}$/.test(id)) return null;
  return {
    id,
    title: String(p.title || p.name || ''),
    trackCount: Number(p.count_tracks != null ? p.count_tracks : p.countTracks) || 0,
    coverUrl: buildCover(p.url_cover || p.urlCover || (p.cover && p.cover.url_cover)),
    owned: true,
  };
}

async function doSearch(q, page) {
  const keyword = String(q || '').trim();
  if (!keyword) return { tracks: [], hasMore: false };
  const p = Number(page) > 0 ? Number(page) : 1;
  const params = pcParams({
    q: keyword,
    cursor: String((p - 1) * 20),
    search_id: crypto.randomUUID(),
    search_method: 'input',
    debug_params: '',
    from_search_id: '',
    search_scene: '',
    _rticket: String(Date.now()),
  });
  const j = await apiGet('/luna/pc/search/all', params, true);
  const groups = j.result_groups || (j.data && j.data.result_groups) || [];
  const group = groups.find((g) => g && (g.id === 'tracks' || g.id === 'track'));
  const tracks = [];
  for (const item of (group && group.data) || []) {
    const t = item && item.entity && item.entity.track;
    const normalized = normalizeTrack(t);
    if (normalized) tracks.push(normalized);
  }
  return { tracks, hasMore: !!(group && group.has_more) };
}

async function doPlaylists() {
  const j = await apiGet('/luna/pc/me/playlist', pcParams({ cursor: '', count: '50' }));
  const playlists = (Array.isArray(j.playlists) ? j.playlists : []).map(normalizePlaylist).filter(Boolean);
  return { playlists };
}

async function doPlaylist(id) {
  if (!/^\d{1,25}$/.test(String(id || ''))) fail('无效的汽水音乐歌单 ID。');
  let cursor = '';
  const seenCursors = new Set();
  const seenTracks = new Set();
  const tracks = [];
  let pages = 0;
  while (pages < 30) {
    pages++;
    const j = await apiGet('/luna/pc/playlist/detail', pcParams({
      playlist_id: String(id), cursor: cursor, count: '100',
    }));
    for (const resource of j.media_resources || []) {
      if (!resource || resource.type !== 'track') continue;
      const t = resource.entity && resource.entity.track_wrapper && resource.entity.track_wrapper.track;
      const normalized = normalizeTrack(t);
      if (!normalized || seenTracks.has(normalized.id)) continue;
      seenTracks.add(normalized.id);
      tracks.push(normalized);
    }
    const next = typeof j.next_cursor === 'string' ? j.next_cursor.trim() : '';
    if (!j.has_more || !next || next === cursor || seenCursors.has(next)) break;
    seenCursors.add(cursor);
    cursor = next;
  }
  return { tracks };
}

async function doMe() {
  const j = await apiGet('/luna/pc/me', pcParams());
  const info = j.my_info || {};
  const cover = buildCover(info.larger_avatar_url || info.medium_avatar_url);
  return {
    id: String(info.id || ''),
    nickname: String(info.nickname || info.public_name || ''),
    avatarUrl: cover,
    vip: !!info.is_vip,
    vipStage: String(info.vip_stage || ''),
  };
}

async function fetchTrackV2(trackId) {
  if (!/^\d{1,25}$/.test(String(trackId || ''))) fail('无效的汽水音乐歌曲 ID。');
  const id = String(trackId);
  if (state.trackCache.has(id)) return state.trackCache.get(id);
  const dev = loadDevice();
  const params = pcParams({
    version_name: '3.3.0', version_code: '30030000',
  });
  params.set('device_id', dev.deviceId);
  const url = 'https://api.qishui.com/luna/pc/track_v2?' + params.toString();
  const body = JSON.stringify({
    track_id: id,
    media_type: 'track',
    queue_type: 'favorite_track_playlist',
    scene_name: 'library',
  });
  const headers = {
    'User-Agent': 'LunaPC/3.8.0(467160162)',
    'x-luna-background-type': 'foreground',
    'x-luna-is-background-req': '0',
    'x-luna-is-local-user': '1',
    'Content-Type': 'application/json; charset=utf-8',
    'X-SS-STUB': crypto.createHash('md5').update(body).digest('hex').toUpperCase(),
  };
  const cookie = getCookie();
  if (cookie) headers['Cookie'] = cookie;
  const signed = signedHeaders(url, headers);
  signed['Content-Length'] = Buffer.byteLength(body);
  let res;
  try { res = await httpRequest(url, { method: 'POST', headers: signed, body: body, timeoutMs: 30000 }); } catch (e) {
    fail('汽水音乐网络请求失败：' + (e && e.message ? e.message : e));
  }
  if (res.status !== 200) fail('汽水音乐播放接口 HTTP ' + res.status);
  const j = parseApiJson(res.body);
  if (state.trackCache.size >= 24) {
    const first = state.trackCache.keys().next().value;
    state.trackCache.delete(first);
  }
  state.trackCache.set(id, j);
  return j;
}

function parseSodaLyric(raw) {
  const out = [];
  for (const rawLine of String(raw || '').split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line) continue;
    const m = /^\[(\d+),\d+\](.*)$/.exec(line);
    if (!m) continue;
    const start = Number(m[1]);
    const text = m[2].replace(/<[^>]*>/g, '');
    const mm = Math.floor(start / 60000);
    const ss = Math.floor((start % 60000) / 1000);
    const cc = Math.floor((start % 1000) / 10);
    const pad = (n) => String(n).padStart(2, '0');
    out.push('[' + pad(mm) + ':' + pad(ss) + '.' + pad(cc) + ']' + text);
  }
  return out.join('\n');
}

async function doLyrics(id) {
  const j = await fetchTrackV2(id);
  const raw = (j.lyric && j.lyric.content) || '';
  return { lrc: parseSodaLyric(raw) };
}

function chooseVideo(j, preferred) {
  const tp = j.track_player || {};
  const vm = asObject(tp.video_model);
  const values = [];
  for (const v of vm.video_list || []) {
    if (!v || !v.main_url) continue;
    const meta = asObject(v.video_meta);
    values.push({ video: v, meta: meta, quality: String(meta.quality || '') });
  }
  const preference = [];
  if (preferred) preference.push(String(preferred));
  for (const q of [DEFAULT_QUALITY, 'hi_res', 'highest', 'lossless', 'spatial', 'higher', 'medium']) {
    if (q && preference.indexOf(q) < 0) preference.push(q);
  }
  for (const q of preference) {
    const found = values.find((v) => v.quality === q);
    if (found) return found;
  }
  return values[0] || null;
}

function popcount(x) {
  let c = 0;
  while (x) { c += x & 1; x >>>= 1; }
  return c;
}

function base36(b) {
  if (b >= 0x30 && b <= 0x39) return b - 0x30;
  if (b >= 0x61 && b <= 0x7a) return b - 0x61 + 10;
  return 0xff;
}

function spadeInner(bytes) {
  const buff = Buffer.concat([Buffer.from([0xfa, 0x55]), bytes]);
  const out = Buffer.alloc(bytes.length);
  for (let i = 0; i < bytes.length; i++) {
    let value = (bytes[i] ^ buff[i]) - popcount(i) - 21;
    while (value < 0) value += 255;
    out[i] = value & 0xff;
  }
  return out;
}

function extractSpadeKey(spade) {
  const b = Buffer.from(String(spade || '').trim(), 'base64');
  if (b.length < 3) fail('汽水音乐解密密钥无效。');
  const padding = (b[0] ^ b[1] ^ b[2]) - 48;
  if (padding < 0 || b.length < padding + 2) fail('汽水音乐解密密钥无效。');
  const tmp = spadeInner(b.subarray(1, b.length - padding));
  const skip = base36(tmp[0]);
  const end = tmp.length - skip;
  if (skip === 0xff || end > tmp.length || end < 1) fail('汽水音乐解密密钥无效。');
  const hex = tmp.subarray(1, end).toString('utf8');
  if (!/^[0-9a-fA-F]{32}$/.test(hex)) fail('汽水音乐解密密钥无效。');
  return Buffer.from(hex, 'hex');
}

function u32(b, o) { return b.readUInt32BE(o); }
function u64(b, o) { return b.readUInt32BE(o) * 0x100000000 + b.readUInt32BE(o + 4); }

function childBoxes(buf, start, end) {
  const out = [];
  let p = start;
  while (p + 8 <= end) {
    let size = u32(buf, p);
    const type = buf.toString('latin1', p + 4, p + 8);
    let hdr = 8;
    if (size === 1) { size = u64(buf, p + 8); hdr = 16; }
    else if (size === 0) size = end - p;
    if (size < hdr || p + size > end) fail('音频文件结构异常（' + type + '）。');
    out.push({ type: type, start: p, payload: p + hdr, end: p + size, size: size });
    p += size;
  }
  return out;
}

function childBox(buf, box, type) {
  return childBoxes(buf, box.payload, box.end).find((b) => b.type === type);
}

function findPath(buf, root, types) {
  let cur = root;
  for (const t of types) {
    cur = childBox(buf, cur, t);
    if (!cur) return null;
  }
  return cur;
}

function decryptCenc(buf, encryptInfo) {
  const enc = asObject(encryptInfo);
  if (!enc || !enc.spade_a || enc.encrypt === false) return Buffer.from(buf);
  if (String(enc.encryption_method || 'cenc-aes-ctr') !== 'cenc-aes-ctr') {
    fail('不支持的汽水音乐加密方式：' + String(enc.encryption_method || ''));
  }
  const key = extractSpadeKey(enc.spade_a);
  const d = buf;
  const top = childBoxes(d, 0, d.length);
  const moov = top.find((b) => b.type === 'moov');
  if (!moov) fail('音频文件缺少 moov。');
  const trak = childBox(d, moov, 'trak');
  if (!trak) fail('音频文件缺少 trak。');
  const stbl = findPath(d, trak, ['mdia', 'minf', 'stbl']);
  if (!stbl) fail('音频文件缺少 stbl。');
  const stsd = childBox(d, stbl, 'stsd');
  const stsz = childBox(d, stbl, 'stsz');
  const stsc = childBox(d, stbl, 'stsc');
  const stco = childBox(d, stbl, 'stco') || childBox(d, stbl, 'co64');
  const senc = childBox(d, stbl, 'senc');
  if (!stsd || !stsz || !stsc || !stco || !senc) fail('音频文件缺少必要的加密表。');

  const fixed = u32(d, stsz.payload + 4);
  const count = u32(d, stsz.payload + 8);
  if (count > 5000000) fail('音频样本数量异常。');
  const sizes = [];
  if (fixed) for (let i = 0; i < count; i++) sizes.push(fixed);
  else for (let i = 0; i < count; i++) sizes.push(u32(d, stsz.payload + 12 + 4 * i));
  const scCount = u32(d, stsc.payload + 4);
  const sc = [];
  for (let i = 0; i < scCount; i++) {
    const o = stsc.payload + 8 + i * 12;
    sc.push({ firstChunk: u32(d, o), samplesPerChunk: u32(d, o + 4), desc: u32(d, o + 8) });
  }
  const chunkCount = u32(d, stco.payload + 4);
  const chunks = [];
  for (let i = 0; i < chunkCount; i++) {
    chunks.push(stco.type === 'stco' ? u32(d, stco.payload + 8 + i * 4) : u64(d, stco.payload + 8 + i * 8));
  }
  const sencFlags = u32(d, senc.payload) & 0xffffff;
  const sencCount = u32(d, senc.payload + 4);
  if (sencCount !== sizes.length) fail('音频加密样本数量不匹配。');
  if (sencFlags & 2) fail('该汽水音乐音质使用了暂不支持的 subsample 加密，请换一个音质。');

  const stsdBody = d.subarray(stsd.payload + 8, stsd.end);
  const encaIndex = stsdBody.indexOf('enca');
  if (encaIndex < 4) fail('音频文件缺少加密采样描述。');
  const entryStart = stsd.payload + 8 + encaIndex - 4;
  const entrySize = u32(d, entryStart);
  const entryEnd = entryStart + entrySize;
  const tencAt = d.subarray(entryStart, entryEnd).indexOf('tenc');
  let ivSize = 8;
  if (tencAt >= 0) {
    const tencPayload = entryStart + tencAt + 4;
    const v = d[tencPayload + 7];
    if (v === 8 || v === 16) ivSize = v;
  }
  const out = Buffer.from(d);
  let sampleIndex = 0;
  for (let ci = 0; ci < chunks.length; ci++) {
    let entry = sc[0];
    for (const x of sc) if (x.firstChunk <= ci + 1) entry = x;
    let pos = chunks[ci];
    const n = Math.min(entry.samplesPerChunk, sizes.length - sampleIndex);
    for (let k = 0; k < n; k++, sampleIndex++) {
      const size = sizes[sampleIndex];
      const p = pos;
      pos += size;
      if (p + size > d.length) fail('音频样本超出文件边界。');
      const iv = Buffer.alloc(16, 0);
      const ivStart = senc.payload + 8 + sampleIndex * ivSize;
      if (ivStart + ivSize > senc.end) fail('音频加密 IV 超出边界。');
      d.copy(iv, 0, ivStart, ivStart + ivSize);
      const dec = crypto.createDecipheriv('aes-128-ctr', key, iv);
      dec.setAutoPadding(false);
      const plain = Buffer.concat([dec.update(d.subarray(p, p + size)), dec.final()]);
      plain.copy(out, p);
    }
  }
  if (sampleIndex !== sizes.length) fail('音频样本映射不完整。');
  const frmaAt = d.subarray(entryStart, entryEnd).indexOf('frma');
  const origFmt = frmaAt >= 0 ? d.toString('latin1', entryStart + frmaAt + 4, entryStart + frmaAt + 8) : 'mp4a';
  out.write(origFmt, entryStart + 4, 4, 'latin1');
  return out;
}

function findFfmpeg() {
  if (process.env.QISHUI_FFMPEG) return process.env.QISHUI_FFMPEG;
  const candidates = [
    'D:\\FormatFactory\\ffmpeg.exe',
    'C:\\ffmpeg\\bin\\ffmpeg.exe',
    'C:\\Program Files\\ffmpeg\\bin\\ffmpeg.exe',
    'D:\\ffmpeg\\bin\\ffmpeg.exe',
    'E:\\ffmpeg\\bin\\ffmpeg.exe',
  ];
  for (const root of [process.env.LOCALAPPDATA, process.env.ProgramFiles]) {
    if (root) candidates.push(path.join(root, 'ffmpeg', 'bin', 'ffmpeg.exe'));
  }
  for (const p of (process.env.PATH || '').split(path.delimiter)) {
    if (p) candidates.push(path.join(p, 'ffmpeg.exe'), path.join(p, 'ffmpeg'));
  }
  for (const p of candidates) {
    try { if (fs.statSync(p).isFile()) return p; } catch (_) { /* keep looking */ }
  }
  fail('未找到 ffmpeg。请安装 ffmpeg 并把它加入 PATH，或设置环境变量 QISHUI_FFMPEG。');
}

function runFfmpeg(decPath, outPath) {
  const ffmpeg = findFfmpeg();
  const args = ['-hide_banner', '-loglevel', 'error', '-y', '-i', decPath, '-vn', '-map', '0:a:0',
    '-c:a', 'libmp3lame', '-b:a', '320k', '-f', 'mp3', outPath];
  const r = childProcess.spawnSync(ffmpeg, args, {
    encoding: 'utf8', timeout: 240000, windowsHide: true, maxBuffer: 4 * 1024 * 1024,
  });
  if (r.error) fail('ffmpeg 转码失败：' + r.error.message);
  if (r.status !== 0) {
    const err = String(r.stderr || '').trim().split(/\r?\n/).slice(-1)[0];
    fail('ffmpeg 转码失败' + (err ? '：' + err : '（退出码 ' + r.status + '）'));
  }
}

async function doPlay(id, requestedQuality) {
  const trackId = String(id || '');
  if (!/^\d{1,25}$/.test(trackId)) fail('无效的汽水音乐歌曲 ID。');
  const mp3Path = path.join(CACHE_DIR, trackId + '.mp3');
  const sidecarPath = path.join(CACHE_DIR, trackId + '.json');
  if (fs.existsSync(mp3Path) && fs.statSync(mp3Path).size > 1024) {
    let saved = {};
    try { saved = JSON.parse(fs.readFileSync(sidecarPath, 'utf8')); } catch (_) { /* old cache */ }
    return {
      url: 'http://127.0.0.1:' + PORT + '/audio/' + encodeURIComponent(trackId) + '?token=' + encodeURIComponent(TOKEN),
      trialOnly: !!saved.trialOnly,
      durationMs: Number(saved.durationMs) || 0,
      quality: saved.quality || '',
      size: fs.statSync(mp3Path).size,
    };
  }
  const jobKey = trackId + '|' + String(requestedQuality || '');
  if (state.inflight.has(jobKey)) return state.inflight.get(jobKey);
  const task = preparePlayback(trackId, requestedQuality, mp3Path, sidecarPath)
    .then((info) => {
      if (state.inflight.get(jobKey) === task) state.inflight.delete(jobKey);
      return info;
    }, (e) => {
      if (state.inflight.get(jobKey) === task) state.inflight.delete(jobKey);
      throw e;
    });
  state.inflight.set(jobKey, task);
  return task;
}

async function preparePlayback(trackId, requestedQuality, mp3Path, sidecarPath) {
  const j = await fetchTrackV2(trackId);
  const track = j.track || j.track_info || {};
  const tp = j.track_player || {};
  const vm = asObject(tp.video_model);
  const chosen = chooseVideo(j, requestedQuality);
  if (!chosen) fail('汽水音乐没有返回可播放的音频。');
  const meta = chosen.meta;
  const video = chosen.video;
  const fullMs = Number(vm.video_duration) * 1000;
  const declaredMs = Number(track.duration) || 0;
  const trialOnly = declaredMs > 0 && fullMs > 0 && fullMs < declaredMs - 3000;
  const tmpBase = path.join(CACHE_DIR, '.' + trackId + '-' + process.pid + '-' + Date.now());
  const encPath = tmpBase + '.enc';
  const decPath = tmpBase + '.dec.m4a';
  const outPath = tmpBase + '.mp3';
  try {
    log('downloading', trackId, chosen.quality, meta.size || '?', 'bytes');
    let r;
    try {
      r = await httpRequest(video.main_url, {
        method: 'GET',
        headers: { 'User-Agent': 'LunaPC/3.8.0(467160162)', 'Accept': '*/*' },
        timeoutMs: 180000,
        maxBytes: 80 * 1024 * 1024,
      });
    } catch (e) {
      fail('下载汽水音乐音频失败：' + (e && e.message ? e.message : e));
    }
    if (r.status !== 200) fail('下载汽水音乐音频失败：HTTP ' + r.status);
    if (!r.body || r.body.length < 65536) fail('下载的汽水音乐音频为空或不完整。');
    fs.writeFileSync(encPath, r.body);
    let plain;
    try { plain = decryptCenc(r.body, video.encrypt_info); } catch (e) {
      fail('解密汽水音乐音频失败：' + (e && e.message ? e.message : e));
    }
    fs.writeFileSync(decPath, plain);
    try { runFfmpeg(decPath, outPath); } catch (e) {
      fail(e && e.message ? e.message : String(e));
    }
    if (!fs.existsSync(outPath) || fs.statSync(outPath).size < 1024) fail('ffmpeg 没有生成 MP3 音频。');
    try { fs.unlinkSync(mp3Path); } catch (_) { /* absent */ }
    fs.renameSync(outPath, mp3Path);
    const info = {
      trialOnly: trialOnly,
      durationMs: declaredMs,
      quality: chosen.quality,
      bitrate: Number(meta.bitrate) || 0,
      size: fs.statSync(mp3Path).size,
    };
    try {
      fs.writeFileSync(sidecarPath + '.tmp', JSON.stringify(info));
      fs.renameSync(sidecarPath + '.tmp', sidecarPath);
    } catch (_) { /* the audio is still valid */ }
    log('ready', trackId, chosen.quality, info.size, 'bytes', trialOnly ? '(preview)' : '');
    return {
      url: 'http://127.0.0.1:' + PORT + '/audio/' + encodeURIComponent(trackId) + '?token=' + encodeURIComponent(TOKEN),
      trialOnly: trialOnly,
      durationMs: declaredMs,
      quality: chosen.quality,
      size: info.size,
    };
  } finally {
    safeUnlink(encPath);
    safeUnlink(decPath);
    safeUnlink(outPath);
  }
}

function sendJson(res, status, obj) {
  const body = Buffer.from(JSON.stringify(obj), 'utf8');
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': body.length,
    'Cache-Control': 'no-store',
  });
  res.end(body);
}

function cleanError(err) {
  const s = err && err.message ? err.message : String(err);
  return s.replace(/(Cookie|sessionid|sid_tt|sessionid_ss)=[^;\s]+/gi, '$1=<redacted>');
}

async function handleRequest(req, res) {
  const u = new URL(req.url, 'http://127.0.0.1');
  if (TOKEN && u.searchParams.get('token') !== TOKEN) {
    sendJson(res, 403, { error: 'bad helper token' });
    return;
  }
  if (req.method !== 'GET') {
    sendJson(res, 405, { error: 'method not allowed' });
    return;
  }
  try {
    if (u.pathname === '/status') {
      const cookie = getCookie();
      sendJson(res, 200, {
        ok: true, version: VERSION, cookieFound: !!cookie, cookieError: state.cookieError || '',
        bdmsLoaded: !!state.bdms, cacheDir: CACHE_DIR,
      });
      return;
    }
    if (u.pathname === '/search') {
      sendJson(res, 200, await doSearch(u.searchParams.get('q') || '', u.searchParams.get('page') || '1'));
      return;
    }
    if (u.pathname === '/playlists') {
      sendJson(res, 200, await doPlaylists());
      return;
    }
    if (u.pathname === '/playlist') {
      sendJson(res, 200, await doPlaylist(u.searchParams.get('id') || ''));
      return;
    }
    if (u.pathname === '/me') {
      sendJson(res, 200, await doMe());
      return;
    }
    if (u.pathname === '/lyrics') {
      sendJson(res, 200, await doLyrics(u.searchParams.get('id') || ''));
      return;
    }
    if (u.pathname === '/play') {
      sendJson(res, 200, await doPlay(u.searchParams.get('id') || '', u.searchParams.get('quality') || ''));
      return;
    }
    if (u.pathname.indexOf('/audio/') === 0) {
      const id = decodeURIComponent(u.pathname.slice('/audio/'.length));
      if (!/^\d{1,25}$/.test(id)) { sendJson(res, 400, { error: 'bad track id' }); return; }
      const file = path.join(CACHE_DIR, id + '.mp3');
      let stat;
      try { stat = fs.statSync(file); } catch (_) { sendJson(res, 404, { error: 'audio not prepared' }); return; }
      res.writeHead(200, {
        'Content-Type': 'audio/mpeg',
        'Content-Length': stat.size,
        'Cache-Control': 'no-store',
      });
      if (req.method === 'HEAD') { res.end(); return; }
      const stream = fs.createReadStream(file);
      stream.on('error', () => { try { res.destroy(); } catch (_) { /* ignore */ } });
      stream.pipe(res);
      return;
    }
    sendJson(res, 404, { error: 'not found' });
  } catch (e) {
    log('request failed:', u.pathname, cleanError(e));
    sendJson(res, 502, { error: cleanError(e) });
  }
}

const server = http.createServer((req, res) => {
  Promise.resolve(handleRequest(req, res)).catch((e) => {
    log('unhandled request error:', cleanError(e));
    try { if (!res.headersSent) sendJson(res, 500, { error: cleanError(e) }); else res.destroy(); } catch (_) { /* ignore */ }
  });
});

server.on('error', (e) => {
  log('server error:', cleanError(e));
  process.exit(1);
});

server.listen(0, '127.0.0.1', () => {
  PORT = server.address().port;
  try { ensureBdms(); } catch (e) { log(cleanError(e)); }
  try { getCookie(); } catch (_) { /* per-request errors are reported by the API */ }
  process.stdout.write(READY_PREFIX + ' ' + PORT + '\n');
});

function shutdown() {
  try { server.close(); } catch (_) { /* ignore */ }
  process.exit(0);
}
process.on('SIGTERM', shutdown);
process.on('SIGINT', shutdown);
