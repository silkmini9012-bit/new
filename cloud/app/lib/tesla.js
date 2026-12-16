'use strict';
// Tesla Fleet API (여러 사용자용): 사용자마다 자기 토큰으로 호출, 만료되면 자동 갱신
const https = require('https');
const users = require('./users');

const AUTH_URL = 'https://auth.tesla.com/oauth2/v3/authorize';
const TOKEN_URL = 'https://fleet-auth.prd.vn.cloud.tesla.com/oauth2/v3/token';
const API_BASE = process.env.TESLA_API_BASE || 'https://fleet-api.prd.na.vn.cloud.tesla.com';
const SCOPES = 'openid offline_access user_data vehicle_device_data vehicle_location';

const CLIENT_ID = () => (process.env.TESLA_CLIENT_ID || '').trim();
const CLIENT_SECRET = () => (process.env.TESLA_CLIENT_SECRET || '').trim();

function authorizeUrl(redirectUri, state) {
  const q = new URLSearchParams({
    response_type: 'code',
    client_id: CLIENT_ID(),
    redirect_uri: redirectUri,
    scope: SCOPES,
    state,
    locale: 'ko-KR',
    prompt_missing_scopes: 'true',
  });
  return `${AUTH_URL}?${q}`;
}

async function tokenRequest(params) {
  const res = await fetch(TOKEN_URL, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams(params),
    signal: AbortSignal.timeout(20000),
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok || !data.access_token) throw new Error(`테슬라 토큰 오류 (${res.status}): ${JSON.stringify(data).slice(0, 300)}`);
  return data;
}
const pack = (d, prev = {}) => ({
  access_token: d.access_token,
  refresh_token: d.refresh_token || prev.refresh_token,
  expires_at: Date.now() + (d.expires_in || 28800) * 1000,
});

async function exchangeCode(code, redirectUri) {
  const d = await tokenRequest({ grant_type: 'authorization_code', client_id: CLIENT_ID(), client_secret: CLIENT_SECRET(), code, audience: API_BASE, redirect_uri: redirectUri });
  // id_token의 sub = 테슬라 계정 고유 ID
  let sub = null;
  try {
    sub = JSON.parse(Buffer.from(d.id_token.split('.')[1], 'base64url').toString()).sub;
  } catch {}
  return { tokens: pack(d), sub };
}

async function partnerToken() {
  const d = await tokenRequest({ grant_type: 'client_credentials', client_id: CLIENT_ID(), client_secret: CLIENT_SECRET(), scope: 'openid vehicle_device_data vehicle_location', audience: API_BASE });
  return d.access_token;
}

async function userToken(u) {
  const tok = users.tokens(u);
  if (!tok || !tok.refresh_token) throw Object.assign(new Error('테슬라 로그인이 필요해요'), { relogin: true });
  if (tok.expires_at - Date.now() > 5 * 60 * 1000) return tok.access_token;
  try {
    const d = await tokenRequest({ grant_type: 'refresh_token', client_id: CLIENT_ID(), refresh_token: tok.refresh_token });
    const next = pack(d, tok);
    users.setTokens(u, next);
    return next.access_token;
  } catch (e) {
    if (/invalid_grant|login_required|401/.test(e.message)) e.relogin = true;
    throw e;
  }
}

async function api(method, path, { u, token, body } = {}) {
  const res = await fetch(API_BASE + path, {
    method,
    headers: { Authorization: `Bearer ${token || (await userToken(u))}`, 'Content-Type': 'application/json' },
    body: body ? JSON.stringify(body) : undefined,
    signal: AbortSignal.timeout(30000),
  });
  const text = await res.text();
  let data;
  try {
    data = JSON.parse(text);
  } catch {
    data = { raw: text };
  }
  if (!res.ok) {
    const err = new Error(`Tesla API ${method} ${path} 실패 (${res.status}): ${text.slice(0, 300)}`);
    err.status = res.status;
    throw err;
  }
  return data;
}

// 서명이 필요한 명령(스트리밍 설정)은 tesla-http-proxy를 거침
function viaProxy(u, method, path, body, { host, port, ca }) {
  return new Promise(async (resolve, reject) => {
    let token;
    try {
      token = await userToken(u);
    } catch (e) {
      return reject(e);
    }
    const payload = body ? JSON.stringify(body) : '';
    const req = https.request(
      { host, port, method, path, ca, servername: host, timeout: 60000, headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(payload) } },
      (res) => {
        let text = '';
        res.on('data', (c) => (text += c));
        res.on('end', () => {
          let data;
          try {
            data = JSON.parse(text);
          } catch {
            data = { raw: text };
          }
          if (res.statusCode >= 400) return reject(new Error(`프록시 요청 실패 (${res.statusCode}): ${text.slice(0, 300)}`));
          resolve(data);
        });
      }
    );
    req.on('timeout', () => req.destroy(new Error('프록시 응답 시간 초과')));
    req.on('error', reject);
    req.end(payload);
  });
}

module.exports = { API_BASE, SCOPES, authorizeUrl, exchangeCode, partnerToken, userToken, api, viaProxy };
