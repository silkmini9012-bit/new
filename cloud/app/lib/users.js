'use strict';
// 사용자(테슬라 계정) 저장소 + 세션 + 토큰 암호화
// data/users/<uid>.json, data/vins.json (VIN → 사용자 목록), data/secret.key (토큰 암호화 키)
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const store = require('./store');

function secretKey() {
  const f = store.p('secret.key');
  try {
    return Buffer.from(fs.readFileSync(f, 'utf8').trim(), 'hex');
  } catch {
    const k = crypto.randomBytes(32);
    fs.mkdirSync(path.dirname(f), { recursive: true });
    fs.writeFileSync(f, k.toString('hex'), { mode: 0o600 });
    return k;
  }
}
const KEY = secretKey();

function seal(obj) {
  const iv = crypto.randomBytes(12);
  const c = crypto.createCipheriv('aes-256-gcm', KEY, iv);
  const enc = Buffer.concat([c.update(JSON.stringify(obj), 'utf8'), c.final()]);
  return Buffer.concat([iv, c.getAuthTag(), enc]).toString('base64');
}
function open(str) {
  if (!str) return null;
  try {
    const b = Buffer.from(str, 'base64');
    const d = crypto.createDecipheriv('aes-256-gcm', KEY, b.subarray(0, 12));
    d.setAuthTag(b.subarray(12, 28));
    return JSON.parse(Buffer.concat([d.update(b.subarray(28)), d.final()]).toString('utf8'));
  } catch {
    return null;
  }
}

const safeId = (s) => String(s).replace(/[^a-zA-Z0-9_-]/g, '').slice(0, 64);
const userFile = (uid) => `users/${safeId(uid)}.json`;
const hash = (s) => crypto.createHash('sha256').update(String(s)).digest('hex');

function get(uid) {
  const u = store.readJson(userFile(uid), null);
  return u && u.id ? u : null;
}
function save(u) {
  store.writeJson(userFile(u.id), u);
  return u;
}
function all() {
  try {
    return fs.readdirSync(store.p('users')).filter((f) => f.endsWith('.json')).map((f) => get(f.slice(0, -5))).filter(Boolean);
  } catch {
    return [];
  }
}

function upsertFromLogin(uid, email, tokens) {
  const u = get(uid) || {
    id: safeId(uid),
    createdAt: Date.now(),
    carName: '내 테슬라',
    ntfyTopic: `drivelog-${crypto.randomBytes(9).toString('hex')}`,
    vins: [],
    sessions: [],
    vehicles: {},
  };
  u.email = email || u.email || '';
  u.token = seal(tokens);
  u.lastLogin = Date.now();
  return save(u);
}

function setTokens(u, tokens) {
  u.token = seal(tokens);
  save(u);
}
function tokens(u) {
  return open(u.token);
}

function newSession(u) {
  const t = crypto.randomBytes(32).toString('base64url');
  u.sessions = [...(u.sessions || []).slice(-9), { h: hash(t), at: Date.now() }];
  save(u);
  return `${u.id}.${t}`;
}
function fromSession(cookieVal) {
  if (!cookieVal || !cookieVal.includes('.')) return null;
  const [uid, t] = cookieVal.split('.');
  const u = get(uid);
  if (!u) return null;
  const h = hash(t);
  return (u.sessions || []).some((s) => s.h === h) ? u : null;
}
function dropSession(u, cookieVal) {
  const h = hash((cookieVal || '').split('.')[1] || '');
  u.sessions = (u.sessions || []).filter((s) => s.h !== h);
  save(u);
}

// VIN ↔ 사용자 (한 차를 여러 계정이 함께 볼 수 있음: 공유 운전자)
function vinMap() {
  return store.readJson('vins.json', {});
}
function linkVin(u, vin) {
  const m = vinMap();
  m[vin] = [...new Set([...(m[vin] || []), u.id])];
  store.writeJson('vins.json', m);
  if (!u.vins.includes(vin)) u.vins.push(vin);
  save(u);
}
function usersForVin(vin) {
  return (vinMap()[vin] || []).map(get).filter(Boolean);
}

// 탈퇴: 사용자 파일, VIN 연결 삭제. 아무도 안 보는 차의 주행 기록도 삭제
function remove(u) {
  const m = vinMap();
  const orphan = [];
  for (const vin of u.vins || []) {
    m[vin] = (m[vin] || []).filter((x) => x !== u.id);
    if (!m[vin].length) {
      delete m[vin];
      orphan.push(vin);
    }
  }
  store.writeJson('vins.json', m);
  for (const vin of orphan) fs.rmSync(store.p(`vehicles/${safeId(vin)}`), { recursive: true, force: true });
  fs.rmSync(store.p(userFile(u.id)), { force: true });
  return orphan;
}

module.exports = { seal, open, get, save, all, upsertFromLogin, setTokens, tokens, newSession, fromSession, dropSession, linkVin, usersForVin, vinMap, remove, safeId };
