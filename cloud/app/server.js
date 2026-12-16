'use strict';
// DriveLog 클라우드 서버 (여러 사용자)
//  사용자마다 자기 테슬라 개발자 앱(Client ID/Secret, 월 $10 무료 할인, 요금도 본인)을 씀.
//  테슬라는 개발자 앱마다 다른 도메인을 요구해서, 사용자마다 u-xxxxxx.<BASE_DOMAIN> 전용 주소와 전용 키를 만들어 줌.
//  - 웹/앱 화면 + API + 테슬라 로그인 + 사용자별 공개키 : http://0.0.0.0:8080  (Caddy가 HTTPS 처리, *.BASE_DOMAIN)
//  - 텔레메트리(MQTT) → 사용자별 주행 기록·알림          : mqtt://mosquitto:1883  (차 → BASE_DOMAIN:8443)
const http = require('http');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { execFileSync } = require('child_process');
const mqtt = require('mqtt');
const store = require('./lib/store');
const users = require('./lib/users');
const spaces = require('./lib/spaces');
const tesla = require('./lib/tesla');
const { notify } = require('./lib/notify');
const { reverseGeocode } = require('./lib/kakao');
const { DriveTracker, distanceKm, formatDuration, kakaoMapUrl, parseJsonish, normalizeLocation } = require('./lib/logic');
const { TripRecorder } = require('./lib/trips');

const PORT = Number(process.env.PORT || 8080);
const HOST = spaces.BASE(); // 운영자 도메인. 예: mydrivelog.duckdns.org (차 텔레메트리도 여기로)
const TELEMETRY_PORT = Number(process.env.TELEMETRY_PUBLIC_PORT || 8443);
const PUBLIC = path.join(__dirname, 'public');
const KEY_PATH = '/.well-known/appspecific/com.tesla.3p.public-key.pem';
const EXP_DAYS = 300;
const FIELDS = {
  Gear: { interval_seconds: 1 },
  Location: { interval_seconds: 10 },
  VehicleSpeed: { interval_seconds: 10 },
  Odometer: { interval_seconds: 30 },
  BatteryLevel: { interval_seconds: 60 },
  EnergyRemaining: { interval_seconds: 30 },
};
const log = (...a) => console.log(new Date().toISOString(), ...a);

// ───────── 텔레메트리 서버 설정 / 인증서 ─────────
function telemetryConf() {
  const dir = store.p('telemetry');
  fs.mkdirSync(dir, { recursive: true });
  const conf = {
    host: '0.0.0.0',
    port: 4443,
    log_level: 'info',
    json_log_enable: true,
    namespace: 'tesla_telemetry',
    reliable_ack: false,
    records: { V: ['mqtt'], connectivity: ['mqtt'], alerts: ['logger'], errors: ['logger'] },
    mqtt: { broker: 'mosquitto:1883', client_id: 'fleet-telemetry', topic_base: 'tesla', qos: 1, retained: false },
    tls: { server_cert: '/etc/fleet-telemetry/server-chain.crt', server_key: '/etc/fleet-telemetry/server.key' },
  };
  fs.writeFileSync(path.join(dir, 'config.json'), JSON.stringify(conf, null, 2));
}
telemetryConf();

function telemetryCa() {
  const chain = fs.readFileSync(store.p('telemetry/server-chain.crt'), 'utf8');
  const pems = chain.match(/-----BEGIN CERTIFICATE-----[\s\S]+?-----END CERTIFICATE-----/g) || [];
  const roots = ['isrg-root-x1.pem', 'isrg-root-x2.pem'].map((f) => fs.readFileSync(path.join(__dirname, 'lib', f), 'utf8').trim());
  return [...pems.slice(1), ...roots].join('\n') + '\n';
}

// 사용자 공간의 도메인을 그 사용자의 개발자 앱에 파트너로 등록
async function registerPartner(sp) {
  const c = spaces.creds(sp);
  const token = await tesla.partnerToken(c);
  // 테슬라가 공개키를 받아 가기 전에 HTTPS 인증서가 발급돼 있도록 한 번 불러 둠
  for (let i = 0; i < 6; i++) {
    try {
      const r = await fetch(`https://${sp.host}/.well-known/appspecific/com.tesla.3p.public-key.pem`, { signal: AbortSignal.timeout(15000) });
      if (r.ok) break;
    } catch {}
    await new Promise((r) => setTimeout(r, 5000));
  }
  await tesla.api('POST', '/api/1/partner_accounts', { token, body: { domain: sp.host } });
  sp.partnerAt = Date.now();
  spaces.save(sp);
}

// ───────── 차량 작업 ─────────
async function vehicleStatus(u, vin) {
  const out = { vin, paired: null, configured: false, synced: false, exp: null };
  try {
    const r = await tesla.api('POST', '/api/1/vehicles/fleet_status', { u, body: { vins: [vin] } });
    out.paired = (r.response?.key_paired_vins || []).includes(vin);
  } catch (e) {
    out.error = e.message;
  }
  try {
    const g = await tesla.api('GET', `/api/1/vehicles/${vin}/fleet_telemetry_config`, { u });
    const c = g.response?.config;
    out.configured = !!(c && c.hostname === HOST);
    out.synced = !!(out.configured && g.response?.synced);
    out.exp = c?.exp || null;
  } catch {}
  return out;
}

async function configureVehicle(u, vin) {
  const sp = spaces.get(u.space);
  if (!sp) throw new Error('개발자 앱 연결 정보가 없어요. 처음 설정을 다시 해 주세요.');
  const exp = Math.floor(Date.now() / 1000) + EXP_DAYS * 86400;
  const config = { hostname: HOST, port: TELEMETRY_PORT, ca: telemetryCa(), exp, fields: FIELDS };
  // 사용자 키로 설정에 서명 (테슬라 공식 도구 tesla-jws) → 사용자 토큰으로 전송
  const tmp = path.join(require('os').tmpdir(), `cfg-${crypto.randomBytes(6).toString('hex')}.json`);
  fs.writeFileSync(tmp, JSON.stringify(config));
  let token;
  try {
    token = execFileSync(process.env.TESLA_JWS || 'tesla-jws', ['-key-file', spaces.keyFile(sp), '-fleet', 'sign', 'TelemetryClient', tmp], { encoding: 'utf8', timeout: 20000 }).trim();
  } finally {
    fs.rmSync(tmp, { force: true });
  }
  const res = await tesla.api('POST', '/api/1/vehicles/fleet_telemetry_config_jws', { u, body: { vins: [vin], token } });
  const r = res.response || res;
  const skipped = Object.entries(r.skipped_vehicles || {}).find(([, list]) => Array.isArray(list) && list.includes(vin));
  if (skipped) {
    const hints = {
      missing_key: '차에 가상 키가 아직 없어요. 키 추가를 먼저 해 주세요.',
      unsupported_firmware: '차 소프트웨어가 너무 오래됐어요 (2024.26 이상 필요).',
      unsupported_hardware: '이 차량은 실시간 스트리밍을 지원하지 않아요.',
      max_configs: '이 차에 연결된 다른 앱이 너무 많아요. 안 쓰는 앱 연결을 해제하세요.',
    };
    throw new Error(hints[skipped[0]] || `설정이 거부됐어요 (${skipped[0]})`);
  }
  u.vehicles = { ...(u.vehicles || {}), [vin]: { ...(u.vehicles?.[vin] || {}), exp, configuredAt: Date.now() } };
  users.save(u);
  return { exp };
}

// 만료 30일 전부터 자동 갱신 (사용자 토큰이 살아 있는 동안)
async function renewConfigs() {
  for (const u of users.all()) {
    for (const vin of u.vins || []) {
      const v = u.vehicles?.[vin];
      if (!v?.exp || v.exp * 1000 - Date.now() > 30 * 86400e3) continue;
      try {
        await configureVehicle(u, vin);
        log(`[${vin}] 스트리밍 설정 자동 갱신`);
      } catch (e) {
        log(`[${vin}] 자동 갱신 실패: ${e.message}`);
      }
    }
  }
}

// ───────── 텔레메트리 → 주행 기록 / 알림 ─────────
const KAKAO_REST = process.env.KAKAO_REST_API_KEY || '';
const trackers = new Map();
const recorders = new Map();
const vinDir = (vin) => () => store.p(`vehicles/${users.safeId(vin)}/trips`);
function recorderFor(vin) {
  if (!recorders.has(vin)) recorders.set(vin, new TripRecorder({ dir: vinDir(vin) }));
  return recorders.get(vin);
}
const timeStr = (ms) => new Date(ms).toLocaleTimeString('ko-KR', { timeZone: 'Asia/Seoul', hour: '2-digit', minute: '2-digit' });
const cfgFor = (u) => ({ channels: ['ntfy'], ntfyServer: (process.env.NTFY_SERVER || 'https://ntfy.sh').replace(/\/+$/, ''), ntfyTopic: u.ntfyTopic, carName: u.carName || '내 테슬라', kakaoKey: KAKAO_REST });
async function notifyAll(vin, build) {
  for (const u of users.usersForVin(vin)) {
    if (u.muted) continue;
    const [title, body, url, links] = build(u);
    notify(cfgFor(u), title, body, url, links).catch((e) => log('알림 실패', e.message));
  }
}

function trackerFor(vin) {
  if (trackers.has(vin)) return trackers.get(vin);
  const state = store.readJson('state.json');
  const t = new DriveTracker({
    parkConfirmMs: Number(process.env.PARK_CONFIRM_SECONDS || 60) * 1000,
    initial: state[vin],
    onState: (s) => store.updateJson('state.json', { [vin]: s }),
    onDepart: async (e) => {
      log(`[${vin}] 출발`);
      try {
        recorderFor(vin).start(e.at);
      } catch (err) {
        log('기록 시작 실패', err.message);
      }
      const where = (await reverseGeocode({ kakaoKey: KAKAO_REST }, e.location)) || '';
      notifyAll(vin, (u) => [`🚗 ${u.carName || '내 테슬라'} 출발`, `${timeStr(e.at)} 출발했어요${where ? `\n출발지: ${where}` : ''}`, kakaoMapUrl(e.location, '출발 위치')]);
    },
    onPark: async (e) => {
      log(`[${vin}] 주차`);
      let trip = null;
      try {
        trip = recorderFor(vin).finish(e.at);
      } catch (err) {
        log('기록 저장 실패', err.message);
      }
      const where = (await reverseGeocode({ kakaoKey: KAKAO_REST }, e.location)) || '';
      const lines = [`${timeStr(e.at)} 주차했어요`];
      if (where) lines.push(`위치: ${where}`);
      if (trip) {
        lines.push(`이번 주행: ${trip.distanceKm}km · ${formatDuration(trip.durationMin * 60000)}${trip.batteryUsed != null ? ` · 배터리 ${trip.batteryUsed}%` : ''}`);
        if (trip.whPerKm != null) lines.push(`전비: ${trip.whPerKm}Wh/km`);
      } else {
        const d = distanceKm(e.departLocation, e.location);
        lines.push(`주행 시간: ${formatDuration(e.durationMs)}${d != null ? ` · 직선거리 ${d.toFixed(1)}km` : ''}`);
      }
      const dash = HOST && trip ? `https://${HOST}/#trip=${trip.id}` : null;
      notifyAll(vin, (u) => [`🅿️ ${u.carName || '내 테슬라'} 주차`, lines.join('\n'), kakaoMapUrl(e.location, '주차 위치'), dash ? [{ label: '주행 기록', url: dash }] : []]);
    },
  });
  trackers.set(vin, t);
  return t;
}

function onTelemetry(topic, payload) {
  const parts = topic.split('/');
  const vin = parts[1];
  if (!users.vinMap()[vin]) return; // 가입하지 않은(또는 탈퇴한) 차량은 무시
  if (parts[2] !== 'v') return;
  const field = parts[3];
  const t = trackerFor(vin);
  const rec = recorderFor(vin);
  if (field === 'Location') {
    t.handleLocation(payload);
    rec.location(normalizeLocation(payload));
  } else if (field === 'VehicleSpeed') rec.speed(payload);
  else if (field === 'Odometer') rec.odometer(payload);
  else if (field === 'BatteryLevel') rec.battery(payload);
  else if (field === 'EnergyRemaining') rec.energy(payload);
  else if (field === 'Gear') t.handleGear(payload);
}

// ───────── 웹 ─────────
const TYPES = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css', '.png': 'image/png', '.webmanifest': 'application/manifest+json', '.json': 'application/json' };
function send(res, code, body, type = 'application/json; charset=utf-8', headers = {}) {
  res.writeHead(code, { 'Content-Type': type, 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff', ...headers });
  res.end(typeof body === 'string' || Buffer.isBuffer(body) ? body : JSON.stringify(body));
}
const cookies = (req) => Object.fromEntries((req.headers.cookie || '').split(/;\s*/).filter(Boolean).map((c) => [c.slice(0, c.indexOf('=')), decodeURIComponent(c.slice(c.indexOf('=') + 1))]));
const setCookie = (name, val, maxAge) => `${name}=${encodeURIComponent(val)}; Path=/; Domain=${HOST}; Max-Age=${maxAge}; HttpOnly; Secure; SameSite=Lax`;
async function readBody(req) {
  let s = '';
  for await (const c of req) {
    s += c;
    if (s.length > 1e5) throw new Error('too large');
  }
  try {
    return JSON.parse(s || '{}');
  } catch {
    return {};
  }
}
function sessionUser(req) {
  const c = cookies(req).dl_s || (req.headers.authorization || '').replace(/^Bearer\s+/i, '');
  return users.fromSession(c);
}
const redirectUri = (sp) => `https://${sp.host}/auth/callback`;

function tripsOf(u) {
  const out = [];
  for (const vin of u.vins || []) {
    let idx = [];
    try {
      idx = JSON.parse(fs.readFileSync(path.join(vinDir(vin)(), 'index.json'), 'utf8'));
    } catch {}
    idx.forEach((t) => out.push({ ...t, vin }));
  }
  return out.sort((a, b) => b.start - a.start);
}
function tripFile(u, id) {
  for (const vin of u.vins || []) {
    const f = path.join(vinDir(vin)(), `${id}.json`);
    if (fs.existsSync(f)) return f;
  }
  return null;
}

async function handle(req, res) {
  const url = new URL(req.url, 'http://x');
  const p = url.pathname;

  const sp = spaces.fromHost(req.headers.host);
  if (p === KEY_PATH) return sp ? send(res, 200, spaces.publicKey(sp), 'application/x-pem-file') : send(res, 404, 'not found', 'text/plain');
  if (p === '/healthz') return send(res, 200, { ok: true });
  // Caddy가 인증서를 발급해도 되는 주소인지 물어봄 (운영자 도메인 + 만들어진 사용자 주소만)
  if (p === '/caddy/ask') {
    const d = (url.searchParams.get('domain') || '').toLowerCase();
    return send(res, d === HOST || spaces.fromHost(d) ? 200 : 404, '');
  }
  // 사용자 전용 주소로 들어오면 (로그인 콜백, 공개키 외에는) 운영자 주소로 보냄
  if (sp && p !== '/auth/callback') return send(res, 302, '', 'text/plain', { Location: `https://${HOST}${p}${url.search}` });

  // ── 처음 설정: 내 개발자 앱 만들기 → Client ID/Secret 등록 (로그인 전) ──
  const setupSpace = () => {
    const [sub, tok] = (cookies(req).dl_setup || '').split('.');
    const s = spaces.get(sub);
    return s && s.setupToken === tok ? s : null;
  };
  if (p === '/api/space' && req.method === 'POST') {
    const s = setupSpace() || spaces.create();
    const out = { sub: s.sub, origin: `https://${s.host}`, redirect: `https://${s.host}/auth/callback`, hasCreds: !!s.clientId, partner: !!s.partnerAt };
    return send(res, 200, out, undefined, { 'Set-Cookie': setCookie('dl_setup', `${s.sub}.${s.setupToken}`, 30 * 86400) });
  }
  if (p === '/api/space/credentials' && req.method === 'POST') {
    const s = setupSpace();
    if (!s) return send(res, 400, { error: '처음부터 다시 시작해 주세요.' });
    const { clientId, clientSecret } = await readBody(req);
    if (!/^[\w-]{20,80}$/.test(clientId || '') || !(clientSecret || '').trim()) return send(res, 400, { error: 'Client ID와 Client Secret을 정확히 붙여 넣어 주세요.' });
    spaces.setCreds(s, clientId.trim(), clientSecret.trim());
    try {
      await registerPartner(s);
    } catch (e) {
      const m = e.message;
      const hint = /401|invalid_client|unauthorized/i.test(m) ? 'Client ID 또는 Secret이 맞지 않아요.'
        : /origin|allowed|domain/i.test(m) ? `개발자 앱의 "허용되는 출처 URL"에 https://${s.host} 가 있는지 확인해 주세요.`
        : /taken/i.test(m) ? '이 주소는 이미 다른 개발자 앱에 등록돼 있어요. 처음부터 다시 시작해 주세요.'
        : /payment|billing|402/i.test(m) ? '개발자 계정에 결제 정보를 먼저 등록해 주세요.'
        : '테슬라 확인에 실패했어요. 개발자 앱이 승인됐는지 확인 후 다시 시도해 주세요.';
      log('파트너 등록 실패', s.sub, m);
      return send(res, 400, { error: hint, detail: m.slice(0, 200) });
    }
    return send(res, 200, { ok: true });
  }

  // ── 테슬라 로그인 (사용자 자신의 개발자 앱으로) ──
  if (p === '/auth/login') {
    const s = setupSpace() || spaces.get(url.searchParams.get('space'));
    if (!s?.clientId) return send(res, 302, '', 'text/plain', { Location: '/' });
    const state = `${s.sub}.${crypto.randomBytes(12).toString('hex')}${url.searchParams.get('app') ? '.app' : ''}`;
    return send(res, 302, '', 'text/plain', { Location: tesla.authorizeUrl(s.clientId, redirectUri(s), state), 'Set-Cookie': setCookie('dl_st', state, 900) });
  }
  if (p === '/auth/callback') {
    const state = url.searchParams.get('state') || '';
    const code = url.searchParams.get('code');
    const fromApp = state.endsWith('.app');
    const s = spaces.get(state.split('.')[0]);
    if (!code || !s || s.sub !== sp?.sub || (!fromApp && cookies(req).dl_st !== state)) return send(res, 400, page('로그인 실패', '다시 시도해 주세요.'), 'text/html; charset=utf-8');
    try {
      const { tokens, sub } = await tesla.exchangeCode(code, redirectUri(s), spaces.creds(s));
      let email = '';
      try {
        email = (await tesla.api('GET', '/api/1/users/me', { token: tokens.access_token })).response?.email || '';
      } catch {}
      const u = users.upsertFromLogin(sub || crypto.createHash('sha256').update(email || tokens.refresh_token).digest('hex').slice(0, 32), email, tokens);
      // 공간 연결: 한 사람 = 한 개발자 앱. 예전 공간이 다르면 새 것으로 바꿈
      if (u.space && u.space !== s.sub && spaces.get(u.space)?.owner === u.id) spaces.remove(spaces.get(u.space));
      u.space = s.sub;
      s.owner = u.id;
      spaces.save(s);
      try {
        const list = (await tesla.api('GET', '/api/1/vehicles', { u })).response || [];
        list.forEach((v) => users.linkVin(u, v.vin));
        u.vehicles = { ...(u.vehicles || {}) };
        list.forEach((v) => (u.vehicles[v.vin] = { ...(u.vehicles[v.vin] || {}), name: v.display_name || '' }));
        if (list[0]?.display_name && u.carName === '내 테슬라') u.carName = list[0].display_name;
      } catch (e) {
        log('차량 목록 실패', e.message);
      }
      users.save(u);
      const sess = users.newSession(u);
      log(`로그인: ${u.id.slice(0, 8)} (${s.sub}, ${(u.vins || []).length}대)`);
      if (fromApp) return send(res, 302, '', 'text/plain', { Location: `drivelog://auth?s=${encodeURIComponent(sess)}` });
      return send(res, 302, '', 'text/plain', { Location: `https://${HOST}/`, 'Set-Cookie': setCookie('dl_s', sess, 400 * 86400) });
    } catch (e) {
      log('로그인 오류', e.message);
      return send(res, 500, page('로그인 실패', '테슬라 로그인 처리 중 문제가 생겼어요. 개발자 앱의 리디렉션 URI가 맞는지 확인하고 다시 시도해 주세요.'), 'text/html; charset=utf-8');
    }
  }
  if (p === '/auth/session') {
    const ss = url.searchParams.get('s') || '';
    if (!users.fromSession(ss)) return send(res, 302, '', 'text/plain', { Location: '/' });
    return send(res, 302, '', 'text/plain', { Location: '/', 'Set-Cookie': setCookie('dl_s', ss, 400 * 86400) });
  }

  // ── 화면 ──
  if (!p.startsWith('/api/')) {
    const f = p === '/' ? 'index.html' : p.slice(1);
    const full = path.join(PUBLIC, path.normalize(f).replace(/^(\.\.[/\\])+/, ''));
    if (full.startsWith(PUBLIC) && fs.existsSync(full) && fs.statSync(full).isFile()) return send(res, 200, fs.readFileSync(full), TYPES[path.extname(full)] || 'application/octet-stream');
    return send(res, 404, 'not found', 'text/plain');
  }

  // ── API (로그인 필요) ──
  const u = sessionUser(req);
  if (p === '/api/config') return send(res, 200, { host: HOST, kakaoJsKey: process.env.KAKAO_JS_KEY || '', ntfyServer: process.env.NTFY_SERVER || 'https://ntfy.sh', operator: process.env.OPERATOR_NAME || '', contact: process.env.OPERATOR_CONTACT || '', devPortal: 'https://developer.tesla.com' });
  if (!u) return send(res, 401, { error: 'login' });

  try {
    if (p === '/api/me') {
      return send(res, 200, { id: u.id, email: u.email, carName: u.carName, ntfyTopic: u.ntfyTopic, ntfyServer: process.env.NTFY_SERVER || 'https://ntfy.sh', vins: u.vins, vehicles: u.vehicles || {}, onboarded: !!u.onboarded, host: HOST, spaceHost: spaces.get(u.space)?.host || '' });
    }
    if (p === '/api/status' && req.method === 'GET') {
      const vin = url.searchParams.get('vin') || u.vins[0];
      if (!u.vins.includes(vin)) return send(res, 404, { error: 'vin' });
      return send(res, 200, { ...(await vehicleStatus(u, vin)), keyLink: `https://tesla.com/_ak/${spaces.get(u.space)?.host}?vin=${vin}` });
    }
    if (p === '/api/configure' && req.method === 'POST') {
      const { vin } = await readBody(req);
      if (!u.vins.includes(vin)) return send(res, 404, { error: 'vin' });
      return send(res, 200, await configureVehicle(u, vin));
    }
    if (p === '/api/refresh-vehicles' && req.method === 'POST') {
      const list = (await tesla.api('GET', '/api/1/vehicles', { u })).response || [];
      list.forEach((v) => users.linkVin(u, v.vin));
      return send(res, 200, { vins: users.get(u.id).vins });
    }
    if (p === '/api/settings' && req.method === 'POST') {
      const b = await readBody(req);
      if (typeof b.carName === 'string') u.carName = b.carName.slice(0, 30) || '내 테슬라';
      if (typeof b.onboarded === 'boolean') u.onboarded = b.onboarded;
      if (typeof b.muted === 'boolean') u.muted = b.muted;
      users.save(u);
      return send(res, 200, { ok: true });
    }
    if (p === '/api/notify-test' && req.method === 'POST') {
      const ok = await notify(cfgFor(u), '🔔 DriveLog 알림 테스트', '이 알림이 보이면 출발·주차 알림도 받을 수 있어요.', null);
      return send(res, 200, { ok: ok !== false });
    }
    if (p === '/api/logout' && req.method === 'POST') {
      users.dropSession(u, cookies(req).dl_s);
      return send(res, 200, { ok: true }, undefined, { 'Set-Cookie': setCookie('dl_s', '', 0) });
    }
    if (p === '/api/account' && req.method === 'DELETE') {
      // 탈퇴: 차량 스트리밍 설정 해제 시도 → 데이터 삭제
      for (const vin of u.vins || []) {
        if (users.usersForVin(vin).length > 1) continue;
        try {
          await tesla.api('DELETE', `/api/1/vehicles/${vin}/fleet_telemetry_config`, { u });
        } catch {}
      }
      users.remove(u);
      const msp = spaces.get(u.space);
      if (msp && msp.owner === u.id) spaces.remove(msp);
      log(`탈퇴: ${u.id.slice(0, 8)}`);
      return send(res, 200, { ok: true }, undefined, { 'Set-Cookie': setCookie('dl_s', '', 0) });
    }
    // ── 기존 대시보드가 쓰는 API (내 차량 것만) ──
    if (p === '/api/trips') return send(res, 200, tripsOf(u));
    if (p === '/api/current') {
      for (const vin of u.vins || []) {
        try {
          const c = JSON.parse(fs.readFileSync(path.join(vinDir(vin)(), 'current.json'), 'utf8'));
          if (c && c.start) return send(res, 200, c);
        } catch {}
      }
      return send(res, 200, 'null');
    }
    const m = p.match(/^\/api\/trips\/(\d{8}-\d{6})$/);
    if (m) {
      const f = tripFile(u, m[1]);
      return f ? send(res, 200, fs.readFileSync(f)) : send(res, 404, { error: 'not found' });
    }
    return send(res, 404, { error: 'not found' });
  } catch (e) {
    if (e.relogin) return send(res, 401, { error: 'login', message: '테슬라 로그인이 만료됐어요. 다시 로그인해 주세요.' });
    log('API 오류', p, e.message);
    return send(res, 500, { error: e.message });
  }
}

const page = (t, m) => `<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width"><body style="font-family:sans-serif;background:#111214;color:#eee;padding:40px 24px;text-align:center"><h2>${t}</h2><p style="color:#9aa0a8">${m}</p><p><a style="color:#3e7bfa" href="/">처음으로</a></p></body>`;

// /api/settings GET: 기존 화면 호환 (차 이름, VIN, 카카오 키)
const origHandle = handle;
async function handleCompat(req, res) {
  const url = new URL(req.url, 'http://x');
  if (url.pathname === '/api/settings' && req.method === 'GET') {
    const u = sessionUser(req);
    if (!u) return send(res, 401, { error: 'login' });
    const vin = u.vins?.[0] || '';
    return send(res, 200, { carName: u.carName, vin: vin ? `…${vin.slice(-6)}` : '', kakaoJsKey: process.env.KAKAO_JS_KEY || '' });
  }
  return origHandle(req, res);
}

if (require.main === module) {
  if (!HOST) log('⚠ BASE_DOMAIN이 비어 있어요 (.env)');
  http.createServer((req, res) => handleCompat(req, res).catch((e) => send(res, 500, { error: e.message }))).listen(PORT, '0.0.0.0', () => log(`DriveLog 서버 http://0.0.0.0:${PORT}  (공개 주소 https://${HOST})`));
  const client = mqtt.connect(process.env.MQTT_URL || 'mqtt://mosquitto:1883', { reconnectPeriod: 3000 });
  client.on('connect', () => {
    log('MQTT 연결');
    client.subscribe('tesla/+/v/+');
  });
  client.on('message', (t, msg) => {
    try {
      onTelemetry(t, msg);
    } catch (e) {
      log('텔레메트리 처리 오류', e.message);
    }
  });
  setInterval(spaces.cleanup, 24 * 3600e3);
  setInterval(() => renewConfigs().catch(() => {}), 12 * 3600e3);
  setTimeout(() => renewConfigs().catch(() => {}), 60e3);
}

module.exports = { handle: handleCompat, onTelemetry, configureVehicle, vehicleStatus };
