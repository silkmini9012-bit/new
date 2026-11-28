'use strict';
// 가는길에 - 경로 주변 검색 서버
// Node.js 18 이상, 외부 패키지 없이 실행됩니다.
// 카카오 REST API 키는 이 서버에만 두고, 브라우저에는 지도용 JavaScript 키만 전달합니다.

const http = require('http');
const fs = require('fs');
const os = require('os');
const path = require('path');

loadEnv(path.join(__dirname, '.env'));

const PORT = Number(process.env.PORT) || 3000;
const HOST = process.env.HOST || '0.0.0.0';
const REST_KEY = (process.env.KAKAO_REST_KEY || '').trim();
const JS_KEY = (process.env.KAKAO_JS_KEY || '').trim();
const PUBLIC_DIR = path.join(__dirname, 'public');

if (typeof fetch !== 'function') {
  console.error('Node.js 18 이상이 필요합니다. (현재 ' + process.version + ')');
  process.exit(1);
}
if (!REST_KEY || !JS_KEY) {
  console.error('\n[설정 필요] .env 파일에 KAKAO_REST_KEY 와 KAKAO_JS_KEY 를 넣어주세요. (README.md 참고)\n');
  process.exit(1);
}

// ---------- 유틸 ----------
function loadEnv(file) {
  if (!fs.existsSync(file)) return;
  for (const line of fs.readFileSync(file, 'utf8').split(/\r?\n/)) {
    const m = line.match(/^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*?)\s*$/);
    if (m && !(m[1] in process.env)) process.env[m[1]] = m[2].replace(/^["']|["']$/g, '');
  }
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function num(v, min, max) {
  if (v === null || v === undefined || v === '') return null;
  const n = Number(v);
  return Number.isFinite(n) && n >= min && n <= max ? n : null;
}

function parseXY(s) {
  const parts = String(s || '').split(',');
  if (parts.length !== 2) return null;
  const x = num(parts[0], -180, 180);
  const y = num(parts[1], -90, 90);
  return x === null || y === null ? null : [x, y];
}

function badRequest(msg) {
  const e = new Error(msg);
  e.status = 400;
  e.expose = true;
  return e;
}

const round6 = (n) => Math.round(n * 1e6) / 1e6;

// 근처 검색 결과 캐시 (같은 지점을 다시 찾을 때 API 호출 절약)
const cache = new Map();
const CACHE_TTL = 10 * 60 * 1000;
const CACHE_MAX = 3000;
function cacheGet(k) {
  const e = cache.get(k);
  if (!e) return undefined;
  if (Date.now() - e.t > CACHE_TTL) { cache.delete(k); return undefined; }
  return e.v;
}
function cacheSet(k, v) {
  if (cache.size >= CACHE_MAX) cache.delete(cache.keys().next().value);
  cache.set(k, { t: Date.now(), v });
}

async function kakaoGet(url, tries = 3) {
  for (let i = 0; ; i++) {
    const res = await fetch(url, { headers: { Authorization: `KakaoAK ${REST_KEY}` } });
    if (res.status === 429 && i < tries - 1) { await sleep(700 * (i + 1)); continue; }
    const text = await res.text();
    let body;
    try { body = JSON.parse(text); } catch { body = { message: text.slice(0, 200) }; }
    if (!res.ok) {
      const e = new Error(body.message || body.msg || `카카오 API 오류 (${res.status})`);
      e.status = res.status;
      throw e;
    }
    return body;
  }
}

function slimPlace(d) {
  return {
    id: d.id,
    name: d.place_name,
    category: (d.category_name || '').split(' > ').slice(-2).join(' > '),
    phone: d.phone || '',
    address: d.road_address_name || d.address_name || '',
    x: Number(d.x),
    y: Number(d.y),
    url: d.place_url || '',
  };
}

// ---------- API ----------
const handlers = {
  // 지도용 JavaScript 키 (브라우저에 노출되어도 되는 키, 도메인 등록으로 보호됨)
  '/api/config': async () => ({ jsKey: JS_KEY }),

  // 출발지/도착지 자동완성: 장소 키워드 검색
  '/api/search': async (q) => {
    const query = (q.get('q') || '').trim().slice(0, 100);
    if (!query) return { places: [] };
    const p = new URLSearchParams({ query, size: '10' });
    const x = num(q.get('x'), -180, 180);
    const y = num(q.get('y'), -90, 90);
    if (x !== null && y !== null) { p.set('x', String(x)); p.set('y', String(y)); }
    const body = await kakaoGet(`https://dapi.kakao.com/v2/local/search/keyword.json?${p}`);
    return { places: (body.documents || []).map(slimPlace) };
  },

  // 자동차 길찾기 → 경로 좌표 목록으로 펼쳐서 반환
  '/api/route': async (q) => {
    const o = parseXY(q.get('origin'));
    const d = parseXY(q.get('destination'));
    if (!o || !d) throw badRequest('출발지/도착지 좌표가 올바르지 않습니다.');
    const pr = q.get('priority');
    const priority = ['RECOMMEND', 'TIME', 'DISTANCE'].includes(pr) ? pr : 'RECOMMEND';
    const p = new URLSearchParams({
      origin: `${o[0]},${o[1]}`,
      destination: `${d[0]},${d[1]}`,
      priority,
      summary: 'false',
    });
    const body = await kakaoGet(`https://apis-navi.kakaomobility.com/v1/directions?${p}`);
    const r = body.routes && body.routes[0];
    if (!r) throw badRequest('경로 응답이 비어 있습니다.');
    if (r.result_code !== 0) throw badRequest(r.result_msg || '경로를 찾을 수 없습니다.');

    const pts = [];
    for (const s of r.sections || []) {
      for (const road of s.roads || []) {
        const v = road.vertexes || [];
        for (let i = 0; i + 1 < v.length; i += 2) {
          const pt = [round6(v[i]), round6(v[i + 1])];
          const last = pts[pts.length - 1];
          if (!last || last[0] !== pt[0] || last[1] !== pt[1]) pts.push(pt);
        }
      }
    }
    if (pts.length < 2) throw badRequest('경로 좌표를 받지 못했습니다.');
    const s = r.summary || {};
    return {
      distance: s.distance || 0,
      duration: s.duration || 0,
      toll: (s.fare && s.fare.toll) || 0,
      path: pts,
    };
  },

  // 한 지점 주변에서 검색어 찾기 (거리순)
  '/api/nearby': async (q) => {
    const query = (q.get('q') || '').trim().slice(0, 100);
    if (!query) throw badRequest('검색어가 없습니다.');
    const x = num(q.get('x'), -180, 180);
    const y = num(q.get('y'), -90, 90);
    if (x === null || y === null) throw badRequest('좌표가 올바르지 않습니다.');
    const radius = Math.round(num(q.get('radius'), 1, 20000) || 1000);
    const pages = Math.max(1, Math.min(3, Math.round(num(q.get('pages'), 1, 3) || 1)));

    const key = [query, x.toFixed(5), y.toFixed(5), radius, pages].join('|');
    const hit = cacheGet(key);
    if (hit) return hit;

    const places = [];
    let total = 0;
    for (let page = 1; page <= pages; page++) {
      const p = new URLSearchParams({
        query, x: String(x), y: String(y), radius: String(radius),
        sort: 'distance', size: '15', page: String(page),
      });
      const b = await kakaoGet(`https://dapi.kakao.com/v2/local/search/keyword.json?${p}`);
      places.push(...(b.documents || []).map(slimPlace));
      total = (b.meta && b.meta.pageable_count) || places.length;
      if (!b.meta || b.meta.is_end) break;
    }
    const result = { places, truncated: places.length < total };
    cacheSet(key, result);
    return result;
  },
};

function friendlyError(e) {
  if (e.expose) return { status: e.status, msg: e.message };
  if (e.status === 401) return { status: 502, msg: 'REST API 키가 올바르지 않습니다. .env의 KAKAO_REST_KEY를 확인해 주세요.' };
  if (e.status === 403) return { status: 502, msg: '카카오 API 사용 권한이 없습니다. 카카오 디벨로퍼스에서 카카오맵 사용 설정을 켰는지 확인해 주세요. (' + e.message + ')' };
  if (e.status === 429) return { status: 429, msg: 'API 호출이 너무 많습니다. 잠시 뒤 다시 시도해 주세요.' };
  if (e.status) return { status: 502, msg: e.message };
  return { status: 502, msg: '카카오 서버에 연결하지 못했습니다: ' + e.message };
}

// ---------- 정적 파일 ----------
const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.png': 'image/png',
  '.svg': 'image/svg+xml',
  '.ico': 'image/x-icon',
  '.webmanifest': 'application/manifest+json',
};

function serveStatic(pathname, res) {
  let rel;
  try { rel = decodeURIComponent(pathname); } catch { rel = '/'; }
  if (rel === '/' || rel === '') rel = '/index.html';
  const file = path.resolve(PUBLIC_DIR, '.' + rel);
  if (!file.startsWith(PUBLIC_DIR + path.sep)) { res.writeHead(403); return res.end(); }
  fs.readFile(file, (err, data) => {
    if (err) { res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' }); return res.end('Not found'); }
    res.writeHead(200, {
      'Content-Type': MIME[path.extname(file).toLowerCase()] || 'application/octet-stream',
      'Cache-Control': 'no-cache',
    });
    res.end(data);
  });
}

function sendJSON(res, status, obj) {
  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' });
  res.end(JSON.stringify(obj));
}

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, 'http://localhost');
  const handler = handlers[url.pathname];
  if (!handler) return serveStatic(url.pathname, res);
  if (req.method !== 'GET') return sendJSON(res, 405, { error: 'GET 요청만 지원합니다.' });
  try {
    sendJSON(res, 200, await handler(url.searchParams));
  } catch (e) {
    const { status, msg } = friendlyError(e);
    if (!e.expose) console.error(`[${url.pathname}]`, e.status || '', e.message);
    sendJSON(res, status, { error: msg });
  }
});

server.listen(PORT, HOST, () => {
  console.log('\n가는길에 서버가 켜졌어요.');
  console.log(`  이 PC에서:      http://localhost:${PORT}`);
  for (const list of Object.values(os.networkInterfaces())) {
    for (const a of list || []) {
      if (a.family === 'IPv4' && !a.internal) console.log(`  같은 와이파이:  http://${a.address}:${PORT}`);
    }
  }
  console.log('\n위 주소들을 카카오 디벨로퍼스 > 앱 > 플랫폼 키 > JavaScript 키 > JavaScript SDK 도메인에 등록해야 지도가 보여요.\n');
});
