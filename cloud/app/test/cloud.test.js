// 여러 사용자 격리·세션·텔레메트리 처리 테스트 (테슬라·알림 서버 없이)
const assert = require('assert');
const os = require('os'), fs = require('fs'), path = require('path'), http = require('http');
process.env.DATA_DIR = fs.mkdtempSync(path.join(os.tmpdir(), 'dl-'));
process.env.BASE_DOMAIN = 'mydl.example.com';
process.env.PARK_CONFIRM_SECONDS = '0';
process.env.NTFY_SERVER = 'http://127.0.0.1:9'; // 알림은 실패해도 무방
const users = require('../lib/users');
const spaces = require('../lib/spaces');
const srv = require('../server');

(async () => {
  const a = users.upsertFromLogin('userA', 'a@x.com', { access_token: 'x', refresh_token: 'r', expires_at: Date.now() + 9e6 });
  const b = users.upsertFromLogin('userB', 'b@x.com', { access_token: 'y', refresh_token: 'r2', expires_at: Date.now() + 9e6 });
  users.linkVin(a, 'VINA0000000000001'); users.linkVin(b, 'VINB0000000000002');
  assert.equal(users.tokens(users.get('userA')).access_token, 'x', '토큰 암호화/복호화');
  assert.ok(!fs.readFileSync(path.join(process.env.DATA_DIR, 'users/userA.json'), 'utf8').includes('"x"'), '토큰이 평문으로 저장되면 안 됨');
  const sa = users.newSession(users.get('userA')), sb = users.newSession(users.get('userB'));

  // 차 A 주행 시뮬레이션
  const pub = (vin, f, v) => srv.onTelemetry(`tesla/${vin}/v/${f}`, Buffer.from(typeof v === 'string' ? v : JSON.stringify(v)));
  pub('VINA0000000000001', 'Gear', '"P"'); pub('VINA0000000000001', 'Odometer', 1000);
  pub('VINA0000000000001', 'Gear', '"D"');
  for (let i = 0; i < 5; i++) pub('VINA0000000000001', 'Location', { latitude: 37.5 + i * 0.001, longitude: 127 });
  pub('VINA0000000000001', 'Odometer', 1002); pub('VINA0000000000001', 'Gear', '"P"');
  pub('VINZ9999999999999', 'Gear', '"D"'); // 가입 안 한 차 → 무시
  await new Promise(r => setTimeout(r, 300));

  const server = http.createServer((q, s) => srv.handle(q, s)).listen(0);
  const port = server.address().port;
  const get = (p, sess) => new Promise(res => http.get({ port, path: p, headers: sess ? { cookie: `dl_s=${encodeURIComponent(sess)}` } : {} }, r => { let d = ''; r.on('data', c => d += c); r.on('end', () => res({ status: r.statusCode, body: d })); }));

  assert.equal((await get('/api/me')).status, 401, '로그인 없이 401');
  assert.equal((await get('/api/me', 'userA.wrong')).status, 401, '잘못된 세션 401');
  const ta = JSON.parse((await get('/api/trips', sa)).body), tb = JSON.parse((await get('/api/trips', sb)).body);
  assert.equal(ta.length, 1, 'A는 자기 주행 1건'); assert.equal(tb.length, 0, 'B는 A의 주행을 못 봄');
  assert.equal((await get(`/api/trips/${ta[0].id}`, sb)).status, 404, 'B가 A 주행 상세 접근 불가');
  assert.equal((await get(`/api/trips/${ta[0].id}`, sa)).status, 200, 'A는 상세 접근 가능');
  // 사용자 공간: 전용 주소마다 다른 공개키, 없는 주소는 거부
  const s1 = spaces.create(), s2 = spaces.create();
  const getH = (p, host) => new Promise(res => http.get({ port, path: p, headers: { host } }, r => { let d = ''; r.on('data', c => d += c); r.on('end', () => res({ status: r.statusCode, body: d, loc: r.headers.location })); }));
  const k1 = await getH('/.well-known/appspecific/com.tesla.3p.public-key.pem', s1.host), k2 = await getH('/.well-known/appspecific/com.tesla.3p.public-key.pem', s2.host);
  assert.ok(k1.body.includes('BEGIN PUBLIC KEY') && k1.body !== k2.body, '사용자마다 다른 공개키');
  assert.equal((await getH('/.well-known/appspecific/com.tesla.3p.public-key.pem', 'u-zzzzzz.mydl.example.com')).status, 404, '없는 공간');
  assert.equal((await getH(`/caddy/ask?domain=${s1.host}`, 'app')).status, 200, 'Caddy: 공간 주소 허용');
  assert.equal((await getH('/caddy/ask?domain=evil.mydl.example.com', 'app')).status, 404, 'Caddy: 모르는 주소 거부');
  assert.equal((await getH('/caddy/ask?domain=mydl.example.com', 'app')).status, 200, 'Caddy: 운영자 주소 허용');
  assert.equal((await getH('/', s1.host)).status, 302, '공간 주소 화면 → 운영자 주소로');
  // 처음 설정: 공간 만들기 쿠키
  const sp = await new Promise(res => { const r = http.request({ port, path: '/api/space', method: 'POST', headers: { host: 'mydl.example.com' } }, rr => { let d = ''; rr.on('data', c => d += c); rr.on('end', () => res({ body: JSON.parse(d), cookie: rr.headers['set-cookie'][0] })); }); r.end(); });
  assert.ok(/^u-[a-z0-9]{6}$/.test(sp.body.sub) && sp.body.redirect === `https://${sp.body.sub}.mydl.example.com/auth/callback`, '공간 생성');
  assert.ok(sp.cookie.includes('Domain=mydl.example.com'), '쿠키는 모든 하위 주소 공유');
  // 차량 설정: 사용자 키로 서명 → fleet_telemetry_config_jws 전송 (테슬라/서명 도구는 가짜)
  fs.mkdirSync(path.join(process.env.DATA_DIR, 'telemetry'), { recursive: true });
  const pem = fs.readFileSync(path.join(__dirname, '../lib/isrg-root-x1.pem'), 'utf8');
  fs.writeFileSync(path.join(process.env.DATA_DIR, 'telemetry/server-chain.crt'), pem + '\n' + pem);
  const fake = path.join(process.env.DATA_DIR, 'fakejws.sh');
  fs.writeFileSync(fake, '#!/bin/sh\necho "KEY=$2 APP=$5" >&2\necho fake.jws.token\n'); fs.chmodSync(fake, 0o755);
  process.env.TESLA_JWS = fake;
  const ub = users.get('userB'); ub.space = s2.sub; users.save(ub);
  const realFetch = global.fetch; let sent = null;
  global.fetch = async (u, o) => { if (String(u).includes('fleet_telemetry_config_jws')) { sent = JSON.parse(o.body); return new Response(JSON.stringify({ response: { updated_vehicles: 1 } })); } return realFetch(u, o); };
  const cr = await srv.configureVehicle(users.get('userB'), 'VINB0000000000002');
  global.fetch = realFetch;
  assert.equal(sent.token, 'fake.jws.token', '서명된 토큰 전송'); assert.deepEqual(sent.vins, ['VINB0000000000002']); assert.ok(cr.exp > Date.now() / 1000, '만료일');
  assert.equal((await get('/index.html')).status, 200); assert.equal((await get('/../server.js')).status, 404, '경로 탈출 차단');
  // 탈퇴 → 데이터 삭제
  users.remove(users.get('userA'));
  assert.ok(!fs.existsSync(path.join(process.env.DATA_DIR, 'vehicles/VINA0000000000001')), '탈퇴 시 기록 삭제');
  assert.equal((await get('/api/me', sa)).status, 401, '탈퇴 후 세션 무효');
  server.close(); console.log('모든 테스트 통과 ✓', ta[0].distanceKm + 'km');
  process.exit(0);
})().catch(e => { console.error('실패:', e.message); process.exit(1); });
