// DriveLog 클라우드: 로그인 · 처음 설정(차량 연결) · 계정 메뉴
// 기존 주행 기록 화면(index.html)보다 먼저 실행되어, 로그인 안 했으면 로그인 화면, 설정 전이면 설정 화면을 띄움
(() => {
  const css = `
  .acc { position:fixed; inset:0; z-index:5000; background:var(--bg,#111214); color:var(--text,#eee); overflow:auto; font-family:inherit; }
  .acc .in { max-width:480px; margin:0 auto; padding:36px 22px 40px; }
  .acc h1 { font-size:26px; margin:6px 0 6px; color:var(--text,#eee); }
  .acc h2 { font-size:20px; margin:0 0 6px; color:var(--text,#eee); }
  .acc p, .acc li { color:var(--sub,#9aa0a8); font-size:14px; line-height:1.6; }
  .acc .btn { display:block; width:100%; box-sizing:border-box; text-align:center; padding:15px; border-radius:12px; border:0; background:var(--accent,#3e7bfa); color:#fff; font-size:16px; font-weight:700; text-decoration:none; margin-top:12px; }
  .acc .btn.ghost { background:transparent; border:1px solid var(--line,#2a2d33); color:var(--text,#eee); font-weight:600; }
  .acc .btn:disabled { opacity:.4; }
  .acc .box { border:1px solid var(--line,#2a2d33); border-radius:14px; padding:16px; margin-top:16px; background:var(--card,#1b1d21); }
  .acc .agree { display:flex; gap:10px; align-items:flex-start; margin-top:16px; font-size:14px; }
  .acc .agree input { width:20px; height:20px; margin-top:2px; accent-color:var(--accent,#3e7bfa); flex:none; }
  .acc .steps { display:flex; gap:6px; margin:4px 0 18px; }
  .acc .steps i { flex:1; height:4px; border-radius:2px; background:var(--line,#2a2d33); }
  .acc .steps i.on { background:var(--accent,#3e7bfa); }
  .acc .ok { color:#2ecc71; font-weight:700; }
  .acc .err { color:#ff6b6b; font-size:13px; margin-top:8px; }
  .acc .small { font-size:12px; }
  .acc details summary { cursor:pointer; color:var(--sub,#9aa0a8); font-size:13px; margin-top:10px; }
  .acc input[type=text] { width:100%; box-sizing:border-box; padding:12px; border-radius:10px; border:1px solid var(--line,#2a2d33); background:var(--bg,#111214); color:inherit; font-size:15px; }
  #accBtn { background:none; border:0; color:var(--sub,#9aa0a8); font-size:20px; }
  `;
  const st = document.createElement('style'); st.textContent = css; document.head.appendChild(st);

  const inApp = /DriveLogApp/.test(navigator.userAgent);
  let conf = {}, me = null;
  const $ = (h) => { const d = document.createElement('div'); d.className = 'acc'; d.innerHTML = `<div class="in">${h}</div>`; document.body.appendChild(d); return d; };
  const close = () => document.querySelectorAll('.acc').forEach(x => x.remove());
  const api = (p, o = {}) => fetch(p, { credentials: 'same-origin', headers: { 'Content-Type': 'application/json' }, ...o }).then(async r => ({ status: r.status, data: await r.json().catch(() => ({})) }));
  const esc = (s) => String(s || '').replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

  // ── 로그인 화면 (위치정보 수집 동의 포함) ──
  function loginScreen(msg) {
    close();
    const el = $(`
      <div style="font-size:44px">🚗</div>
      <h1>테슬라 주행 기록</h1>
      <p>출발·주차 알림, 주행 경로와 통계, 주차 위치를 자동으로 기록해 드려요.</p>
      ${msg ? `<p class="err">${esc(msg)}</p>` : ''}
      <div class="box small">
        <b style="color:var(--text)">위치정보 수집·이용 동의 (필수)</b>
        <ul style="padding-left:18px;margin:8px 0 0">
          <li>수집 항목: 차량의 위치, 속도, 기어, 주행거리, 배터리 잔량</li>
          <li>이용 목적: 출발·주차 알림, 주행 기록·통계 제공</li>
          <li>보관 기간: 탈퇴(계정 삭제) 시 즉시 삭제</li>
          <li>수집 방법: 테슬라 공식 Fleet API(테슬라 계정으로 직접 허락)</li>
          <li>제3자 제공: 없음</li>
          ${conf.operator ? `<li>운영자: ${esc(conf.operator)}${conf.contact ? ` · ${esc(conf.contact)}` : ''}</li>` : ''}
        </ul>
      </div>
      <label class="agree"><input type="checkbox" id="agree"> 위 내용을 확인했고, 차량 위치정보 수집·이용에 동의해요.</label>
      <button class="btn" id="go" disabled>시작하기</button>
      <p class="small" style="margin-top:14px">내 테슬라 계정의 API로 동작해요. 테슬라 비밀번호는 이 앱에 저장되지 않아요.</p>`);
    const cb = el.querySelector('#agree'), go = el.querySelector('#go');
    go.textContent = '시작하기';
    cb.onchange = () => (go.disabled = !cb.checked);
    go.onclick = () => devApp();
    const again = document.createElement('div');
    again.innerHTML = `<details><summary>이미 쓰고 있어요 (다른 폰에서 로그인)</summary>
      <p class="small">처음 설정 때 받은 내 전용 코드(u-로 시작)를 입력하세요. 계정 메뉴에서도 볼 수 있어요.</p>
      <input type="text" id="code" placeholder="u-xxxxxx"><button class="btn ghost" id="relog">로그인</button></details>`;
    el.querySelector('.in').appendChild(again);
    again.querySelector('#relog').onclick = () => { const c = again.querySelector('#code').value.trim().toLowerCase(); if (/^u-[a-z0-9]{6}$/.test(c)) location.href = `/auth/login?space=${c}${inApp ? '&app=1' : ''}`; };
  }

  // ── 내 테슬라 개발자 앱 만들기 (사용자 본인 API, 월 $10 무료 할인) ──
  async function devApp() {
    close();
    const sp = (await api('/api/space', { method: 'POST' })).data;
    if (sp.hasCreds && sp.partner) return readyToLogin(sp);
    const copy = (id, v) => `<div style="display:flex;gap:6px;margin-top:6px"><input type="text" readonly value="${esc(v)}" id="${id}" style="flex:1;font-size:13px"><button class="btn ghost" style="width:auto;margin:0;padding:10px 12px" onclick="navigator.clipboard.writeText(document.getElementById('${id}').value);this.textContent='복사됨'">복사</button></div>`;
    const el = $(`<div class="steps"><i class="on"></i><i></i><i></i><i></i></div>
      <h2>내 테슬라 개발자 앱 만들기</h2>
      <p>이 서비스는 <b>내 테슬라 계정의 API</b>로 동작해요. 테슬라가 개인 개발자에게 매달 $10 할인을 줘서, 차 1~2대 기록은 보통 무료로 충분해요. 처음 한 번만 하면 돼요 (약 10분).</p>
      <a class="btn" href="https://developer.tesla.com/dashboard" target="_blank">테슬라 개발자 사이트 열기</a>
      <div class="box small">
        <b style="color:var(--text)">순서</b>
        <ol style="padding-left:18px;margin:8px 0 0">
          <li>테슬라 계정으로 로그인 (처음이면 2단계 인증 설정)</li>
          <li><b>새 앱 만들기</b> → 앱 이름·설명은 자유 (예: 내 주행 기록, 개인용 주행 기록)</li>
          <li>OAuth 방식: <b>인증 코드 + 기기 간(machine-to-machine)</b> 선택</li>
          <li><b>허용된 출처(Origin)</b>에 아래 첫 번째 주소</li>
          <li><b>리디렉션 URI</b>에 아래 두 번째 주소</li>
          <li>권한(범위): <b>차량 정보</b>, <b>차량 위치</b> 체크 (프로필 정보도 체크)</li>
          <li><b>결제 정보</b> 등록 → 사용 한도를 작게 설정해 두면 안심 (월 $10까지 무료 할인)</li>
          <li>만들어진 앱의 <b>Client ID</b>, <b>Client Secret</b>을 복사</li>
        </ol>
      </div>
      <div class="box"><b>허용된 출처</b>${copy('o', sp.origin)}<b style="display:block;margin-top:12px">리디렉션 URI</b>${copy('r', sp.redirect)}
        <p class="small" style="margin-top:10px">내 전용 코드: <b style="user-select:all">${esc(sp.sub)}</b> (다른 폰에서 로그인할 때 필요해요)</p></div>
      <div class="box"><b>만든 앱 정보 붙여 넣기</b>
        <input type="text" id="cid" placeholder="Client ID" style="margin-top:8px" autocomplete="off">
        <input type="text" id="sec" placeholder="Client Secret" style="margin-top:8px" autocomplete="off">
        <button class="btn" id="save">확인</button><div id="msg"></div></div>`);
    el.querySelector('#save').onclick = async (e) => {
      e.target.disabled = true; el.querySelector('#msg').innerHTML = '<p>테슬라에 확인하는 중… (최대 1분)</p>';
      const r = await api('/api/space/credentials', { method: 'POST', body: JSON.stringify({ clientId: el.querySelector('#cid').value.trim(), clientSecret: el.querySelector('#sec').value.trim() }) });
      e.target.disabled = false;
      if (r.status === 200) return readyToLogin(sp);
      el.querySelector('#msg').innerHTML = `<p class="err">${esc(r.data.error || '실패했어요')}</p>`;
    };
  }
  function readyToLogin(sp) {
    close();
    $(`<div class="steps"><i class="on"></i><i class="on"></i><i></i><i></i></div>
      <h2>개발자 앱 연결 완료 ✓</h2>
      <p>이제 내 테슬라 계정으로 로그인해서 차량 접근을 허락해 주세요. 권한 화면에서 <b>차량 정보</b>와 <b>차량 위치</b>를 모두 허용해야 해요.</p>
      <a class="btn" href="/auth/login?space=${esc(sp.sub)}${inApp ? '&app=1' : ''}">테슬라 계정으로 로그인</a>
      <p class="small">내 전용 코드: <b style="user-select:all">${esc(sp.sub)}</b></p>`);
  }

  // ── 처음 설정 ──
  async function onboard(step = 0, vin) {
    close();
    vin = vin || me.vins[0];
    const bar = (n) => `<div class="steps">${[0, 1, 2, 3].map(i => `<i class="${i <= n + 1 ? 'on' : ''}"></i>`).join('')}</div>`;
    if (!me.vins.length) {
      const el = $(`<h2>차량을 찾지 못했어요</h2><p>이 테슬라 계정에 등록된 차량이 없어요. 차량 소유자 계정이나, 차를 공유받은 계정으로 로그인했는지 확인해 주세요.</p>
        <button class="btn" id="re">다시 확인</button><button class="btn ghost" id="out">다른 계정으로 로그인</button>`);
      el.querySelector('#re').onclick = async () => { await api('/api/refresh-vehicles', { method: 'POST' }); me = (await api('/api/me')).data; onboard(0); };
      el.querySelector('#out').onclick = logout;
      return;
    }
    if (step === 0) {
      const el = $(`${bar(0)}<h2>차에 키 추가</h2>
        <p>이 앱이 차의 기록을 받으려면, 테슬라 앱에서 이 서비스의 "가상 키"를 한 번 승인해야 해요.</p>
        ${me.vins.length > 1 ? `<div class="box"><b>차량 선택</b><select id="vin" style="width:100%;margin-top:8px;padding:10px;border-radius:8px;background:var(--bg);color:inherit;border:1px solid var(--line)">${me.vins.map(v => `<option value="${v}" ${v === vin ? 'selected' : ''}>${esc(me.vehicles[v]?.name || '')} …${v.slice(-6)}</option>`).join('')}</select></div>` : ''}
        <ol style="padding-left:18px">
          <li>아래 버튼을 누르면 테슬라 앱이 열려요.</li>
          <li>"키 추가"를 승인하세요.</li>
          <li>차 안에서 키 카드를 태그하라는 안내가 나오면 따라 하세요.</li>
        </ol>
        <a class="btn" id="key" target="_blank">테슬라 앱에서 키 추가</a>
        <button class="btn ghost" id="chk">추가했어요 · 확인하기</button><div id="msg"></div>`);
      const sel = el.querySelector('#vin'); if (sel) sel.onchange = () => onboard(0, sel.value);
      el.querySelector('#key').href = `https://tesla.com/_ak/${me.spaceHost}?vin=${vin}`;
      el.querySelector('#chk').onclick = async (e) => {
        e.target.disabled = true; el.querySelector('#msg').innerHTML = '<p>확인 중…</p>';
        const r = await api(`/api/status?vin=${vin}`);
        e.target.disabled = false;
        if (r.data.paired) return onboard(1, vin);
        el.querySelector('#msg').innerHTML = `<p class="err">아직 키가 확인되지 않아요. 테슬라 앱에서 차를 한 번 열어 깨운 뒤 다시 눌러 주세요.${r.data.error ? `<br><span class="small">${esc(r.data.error)}</span>` : ''}</p>`;
      };
      return;
    }
    if (step === 1) {
      const el = $(`${bar(1)}<h2>실시간 기록 켜기</h2>
        <p>차가 움직일 때 위치·속도 같은 정보를 이 서비스로 보내도록 설정해요. 차가 잠들어 있으면 깨어날 때 적용돼요.</p>
        <button class="btn" id="cfg">실시간 기록 켜기</button><div id="msg"></div>`);
      el.querySelector('#cfg').onclick = async (e) => {
        e.target.disabled = true; el.querySelector('#msg').innerHTML = '<p>설정을 보내는 중… (최대 1분)</p>';
        const r = await api('/api/configure', { method: 'POST', body: JSON.stringify({ vin }) });
        if (r.status === 200) return onboard(2, vin);
        e.target.disabled = false;
        el.querySelector('#msg').innerHTML = `<p class="err">${esc(r.data.error || '실패했어요. 잠시 후 다시 시도해 주세요.')}</p>`;
      };
      return;
    }
    if (step === 2) {
      const host = (me.ntfyServer || 'https://ntfy.sh').replace(/^https?:\/\//, '');
      const el = $(`${bar(2)}<h2>출발·주차 알림 받기</h2>
        <p>알림은 무료 알림 앱 <b>ntfy</b>로 와요. 설치한 뒤 "알림 구독하기"를 누르면 끝이에요.</p>
        <a class="btn ghost" href="https://play.google.com/store/apps/details?id=io.heckel.ntfy" target="_blank">① ntfy 앱 설치 (Play 스토어)</a>
        <a class="btn ghost" href="ntfy://${host}/${me.ntfyTopic}">② 알림 구독하기</a>
        <button class="btn ghost" id="test">③ 테스트 알림 보내기</button><div id="msg"></div>
        <details><summary>구독이 안 되면</summary><p class="small">ntfy 앱 → + 버튼 → 주제 이름에 <b style="user-select:all">${me.ntfyTopic}</b> 입력 (서버: ${host})</p></details>
        <button class="btn" id="done">완료</button>`);
      el.querySelector('#test').onclick = async () => { const r = await api('/api/notify-test', { method: 'POST' }); el.querySelector('#msg').innerHTML = r.data.ok ? '<p class="ok">보냈어요! 알림이 왔는지 확인해 보세요.</p>' : '<p class="err">보내기 실패. 잠시 후 다시 시도해 주세요.</p>'; };
      el.querySelector('#done').onclick = async () => { await api('/api/settings', { method: 'POST', body: JSON.stringify({ onboarded: true }) }); close(); location.reload(); };
    }
  }

  // ── 계정 메뉴 ──
  function menu() {
    close();
    const el = $(`<h2>계정</h2><p class="small">${esc(me.email || '')}${me.spaceHost ? `<br>내 전용 코드: <b style="user-select:all">${esc(me.spaceHost.split('.')[0])}</b>` : ''}</p>
      <div class="box"><b>차 이름</b><input type="text" id="nm" value="${esc(me.carName)}" style="margin-top:8px"><button class="btn ghost" id="save">저장</button></div>
      <button class="btn ghost" id="setup">차량 연결·알림 다시 설정</button>
      <button class="btn ghost" id="test">테스트 알림 보내기</button>
      <button class="btn ghost" id="out">로그아웃</button>
      <button class="btn ghost" id="del" style="color:#ff6b6b;border-color:#ff6b6b55">탈퇴하고 모든 기록 삭제</button>
      <button class="btn" id="cl">닫기</button>`);
    el.querySelector('#save').onclick = async () => { await api('/api/settings', { method: 'POST', body: JSON.stringify({ carName: el.querySelector('#nm').value }) }); location.reload(); };
    el.querySelector('#setup').onclick = () => onboard(0);
    el.querySelector('#test').onclick = async (e) => { const r = await api('/api/notify-test', { method: 'POST' }); e.target.textContent = r.data.ok ? '보냈어요 ✓' : '실패'; };
    el.querySelector('#out').onclick = logout;
    el.querySelector('#del').onclick = async () => {
      if (!confirm('정말 탈퇴할까요? 주행 기록이 모두 삭제되고 되돌릴 수 없어요. (테슬라 개발자 사이트의 내 앱은 직접 삭제해 주세요)')) return;
      await api('/api/account', { method: 'DELETE' }); location.href = '/';
    };
    el.querySelector('#cl').onclick = close;
  }
  async function logout() { await api('/api/logout', { method: 'POST' }); if (window.DriveLogApp?.logout) window.DriveLogApp.logout(); location.href = '/'; }

  // index.html의 load()가 맨 처음 부름: true면 주행 기록 화면을 그려도 됨
  window.DL = {
    async gate() {
      if (!conf.host) conf = (await api('/api/config')).data || {};
      const r = await api('/api/me');
      if (r.status === 401) { loginScreen(r.data.message); return false; }
      me = r.data;
      if (!me.onboarded) { onboard(0); return false; }
      if (!document.getElementById('accBtn')) {
        const b = document.createElement('button'); b.id = 'accBtn'; b.textContent = '⚙'; b.title = '계정'; b.onclick = menu;
        document.querySelector('header')?.appendChild(b);
      }
      return true;
    },
  };
})();
