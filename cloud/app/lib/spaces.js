'use strict';
// "공간" = 사용자 한 명의 테슬라 개발자 앱 연결 정보
//   전용 주소: u-xxxxxx.<BASE_DOMAIN>  (테슬라는 개발자 앱마다 서로 다른 도메인을 요구)
//   전용 키:   data/spaces/<sub>/private-key.pem  (그 주소에서 공개키 제공, 차 설정 서명)
//   Client ID / Secret: 암호화 저장
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const store = require('./store');
const { seal, open } = require('./users');

const BASE = () => (process.env.BASE_DOMAIN || '').trim().toLowerCase();
const valid = (sub) => /^u-[a-z0-9]{6}$/.test(sub);
const file = (sub) => `spaces/${sub}.json`;
const dir = (sub) => store.p(`spaces/${sub}`);

function create() {
  let sub;
  do sub = `u-${crypto.randomBytes(6).toString('base64').replace(/[^a-z0-9]/gi, '').toLowerCase().slice(0, 6).padEnd(6, '0')}`;
  while (get(sub));
  fs.mkdirSync(dir(sub), { recursive: true });
  const { privateKey } = crypto.generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
  fs.writeFileSync(path.join(dir(sub), 'private-key.pem'), privateKey.export({ type: 'sec1', format: 'pem' }), { mode: 0o600 });
  const s = { sub, host: `${sub}.${BASE()}`, createdAt: Date.now(), setupToken: crypto.randomBytes(18).toString('base64url') };
  store.writeJson(file(sub), s);
  return s;
}
function get(sub) {
  if (!valid(sub)) return null;
  const s = store.readJson(file(sub), null);
  return s && s.sub ? s : null;
}
function save(s) {
  store.writeJson(file(s.sub), s);
  return s;
}
function fromHost(host) {
  const h = String(host || '').toLowerCase().split(':')[0];
  const b = BASE();
  if (!b || !h.endsWith(`.${b}`)) return null;
  return get(h.slice(0, -(b.length + 1)));
}
const keyFile = (s) => path.join(dir(s.sub), 'private-key.pem');
const publicKey = (s) => crypto.createPublicKey(fs.readFileSync(keyFile(s))).export({ type: 'spki', format: 'pem' });
function setCreds(s, clientId, clientSecret) {
  s.clientId = clientId;
  s.secret = seal({ clientSecret });
  return save(s);
}
const creds = (s) => ({ clientId: s.clientId || '', clientSecret: open(s.secret)?.clientSecret || '' });
function remove(s) {
  fs.rmSync(dir(s.sub), { recursive: true, force: true });
  fs.rmSync(store.p(file(s.sub)), { force: true });
}
// 30일 넘게 설정을 끝내지 않은 빈 공간 정리
function cleanup() {
  try {
    for (const f of fs.readdirSync(store.p('spaces')).filter((x) => x.endsWith('.json'))) {
      const s = get(f.slice(0, -5));
      if (s && !s.owner && Date.now() - s.createdAt > 30 * 86400e3) remove(s);
    }
  } catch {}
}

module.exports = { BASE, valid, create, get, save, fromHost, keyFile, publicKey, setCreds, creds, remove, cleanup };
