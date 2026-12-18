// FlyMove 카카오 연결 도우미: 버튼 찾기·누르기·빨간 테두리 표시·빈칸 채우기·키 읽기
(function () {
  if (window.__fm) return;

  function vis(e) {
    if (!e) return false;
    var r = e.getBoundingClientRect();
    if (r.width === 0 && r.height === 0) return false;
    var s = getComputedStyle(e);
    return s.visibility !== 'hidden' && s.display !== 'none';
  }
  function txt(e) {
    return ((e.innerText || e.value || e.getAttribute('aria-label') || '') + '').replace(/\s+/g, ' ').trim();
  }
  function scope() {
    var d = document.querySelectorAll('[role=dialog],[aria-modal=true],.modal,[class*=Modal],[class*=modal],[class*=Layer],[class*=layer],[class*=popup],[class*=Popup]');
    for (var i = d.length - 1; i >= 0; i--) if (vis(d[i]) && txt(d[i]).length > 0) return d[i];
    return document;
  }
  function clickable(e) {
    var c = e;
    while (c && c !== document.body) {
      if (/^(A|BUTTON|LABEL)$/.test(c.tagName) || c.getAttribute('role') === 'button' ||
          c.getAttribute('role') === 'switch' || c.getAttribute('role') === 'tab' || c.onclick) return c;
      c = c.parentElement;
    }
    return e;
  }

  var fm = {
    find: function (re, sel, root) {
      re = new RegExp(re);
      root = root || document;
      sel = sel || 'a,button,[role=button],[role=tab],[role=switch],[role=menuitem],label,li,span,div,p,strong';
      var els = root.querySelectorAll(sel), best = null, bl = 1e9;
      for (var i = 0; i < els.length; i++) {
        var e = els[i];
        if (!vis(e)) continue;
        var t = txt(e);
        if (!t || t.length > 40) continue;
        if (re.test(t) && t.length < bl) { best = e; bl = t.length; }
      }
      return best;
    },
    click: function (re, sel, inDialog) {
      var e = this.find(re, sel, inDialog ? scope() : document);
      if (!e) return false;
      e = clickable(e);
      e.scrollIntoView({ block: 'center' });
      e.click();
      return true;
    },
    mark: function (re, sel, inDialog) {
      var e = this.find(re, sel, inDialog ? scope() : document);
      if (!e) return false;
      e = clickable(e);
      if (e.classList.contains('__fmhl')) return true; // 이미 표시됨: 화면을 다시 움직이지 않음
      var old = document.querySelectorAll('.__fmhl');
      for (var i = 0; i < old.length; i++) old[i].classList.remove('__fmhl');
      e.classList.add('__fmhl');
      return true;
    },
    // 라벨 근처 '복사' 버튼 표시 (키가 가려져 있을 때)
    markNear: function (labelRe, btnRe) {
      var lab = this.find(labelRe);
      if (!lab) return false;
      var p = lab;
      for (var j = 0; j < 6 && p; j++) {
        var b = this.find(btnRe, 'button,a,[role=button],span', p);
        if (b) {
          b = clickable(b);
          if (b.classList.contains('__fmhl')) return true;
          var old = document.querySelectorAll('.__fmhl');
          for (var i = 0; i < old.length; i++) old[i].classList.remove('__fmhl');
          b.classList.add('__fmhl');
          b.scrollIntoView({ block: 'center' });
          return true;
        }
        p = p.parentElement;
      }
      return false;
    },
    // 라벨과 가까운 빈 입력칸 채우기 (React 입력칸도 동작)
    fill: function (re, val) {
      re = new RegExp(re);
      var ins = scope().querySelectorAll('input:not([type=hidden]):not([type=checkbox]):not([type=radio]):not([type=file]),textarea');
      for (var i = 0; i < ins.length; i++) {
        var e = ins[i];
        if (!vis(e) || e.value) continue;
        var lab = (e.placeholder || '') + ' ' + (e.getAttribute('aria-label') || '') + ' ' + (e.name || '') + ' ' + (e.id || '');
        if (e.id) {
          var l = document.querySelector('label[for="' + e.id + '"]');
          if (l) lab += ' ' + txt(l);
        }
        var p = e.parentElement;
        for (var j = 0; j < 5 && p; j++) {
          var t = txt(p);
          if (t.length > 80) break;
          lab += ' ' + t;
          p = p.parentElement;
        }
        if (!re.test(lab)) continue;
        var proto = e.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
        Object.getOwnPropertyDescriptor(proto, 'value').set.call(e, val);
        e.dispatchEvent(new Event('input', { bubbles: true }));
        e.dispatchEvent(new Event('change', { bubbles: true }));
        e.dispatchEvent(new Event('blur', { bubbles: true }));
        return 1;
      }
      return 0;
    },
    // 비어 있는 기본 선택상자는 첫 항목으로
    pickSelects: function () {
      var ss = scope().querySelectorAll('select'), n = 0;
      for (var i = 0; i < ss.length; i++) {
        var s = ss[i];
        if (!vis(s) || s.value || s.options.length < 2) continue;
        s.selectedIndex = 1;
        s.dispatchEvent(new Event('change', { bubbles: true }));
        n++;
      }
      return n;
    },
    // 동의 체크박스 모두 체크
    checkAll: function () {
      var root = scope(), n = 0;
      var cb = root.querySelectorAll('input[type=checkbox]');
      for (var i = 0; i < cb.length; i++) {
        var c = cb[i];
        if (c.checked || c.disabled) continue;
        var target = c;
        if (!vis(c)) {
          target = (c.id && document.querySelector('label[for="' + c.id + '"]')) || c.closest('label') || c.parentElement;
        }
        if (target && vis(target)) { target.click(); n++; }
      }
      var rc = root.querySelectorAll('[role=checkbox][aria-checked=false]');
      for (var k = 0; k < rc.length; k++) if (vis(rc[k])) { rc[k].click(); n++; }
      return n;
    },
    // 꺼진 스위치 켜기
    switchOn: function () {
      var sw = document.querySelectorAll('[role=switch][aria-checked=false],input[type=checkbox][role=switch]:not(:checked)');
      for (var i = 0; i < sw.length; i++) {
        var e = sw[i];
        var t = e;
        if (!vis(e)) t = e.closest('label') || e.parentElement;
        if (t && vis(t)) { t.scrollIntoView({ block: 'center' }); t.click(); return true; }
      }
      var off = this.find('^OFF$', 'button,[role=button],label,span,div');
      if (off) { clickable(off).click(); return true; }
      return false;
    },
    markSwitch: function () {
      var e = document.querySelector('[role=switch],input[type=checkbox][role=switch]');
      if (e && !vis(e)) e = e.closest('label') || e.parentElement;
      if (!e) { var off = this.find('^(OFF|ON)$'); e = off && clickable(off); }
      if (!e) return false;
      if (e.classList.contains('__fmhl')) return true;
      var old = document.querySelectorAll('.__fmhl');
      for (var i = 0; i < old.length; i++) old[i].classList.remove('__fmhl');
      e.classList.add('__fmhl');
      e.scrollIntoView({ block: 'center' });
      return true;
    },
    key: function () {
      var t = document.body ? document.body.innerText : '';
      var m = t.match(/REST ?API ?키[^0-9a-f]{0,80}([0-9a-f]{32})/i);
      return m ? m[1] : '';
    },
    nativeKey: function () {
      var t = document.body ? document.body.innerText : '';
      var m = t.match(/네이티브 ?앱 ?키[^0-9a-f]{0,80}([0-9a-f]{32})/i);
      return m ? m[1] : '';
    },
    unmark: function () {
      var old = document.querySelectorAll('.__fmhl');
      for (var i = 0; i < old.length; i++) old[i].classList.remove('__fmhl');
    },
    state: function () {
      var t = document.body ? document.body.innerText : '';
      return {
        u: location.href,
        k: this.key(),
        n: this.nativeKey(),
        t: t.slice(0, 20000),
        dlg: scope() !== document,
        iv: Array.prototype.map.call(document.querySelectorAll('input,textarea'), function (e) { return e.value || ''; }).join('\n').slice(0, 4000),
        lc: (window.__fmClick || {}).t || '',
        la: Date.now() - ((window.__fmClick || {}).at || 0),
        f: !!(document.activeElement && /^(INPUT|TEXTAREA|SELECT)$/.test(document.activeElement.tagName))
      };
    }
  };
  window.__fm = fm;

  // 사용자가 무엇을 눌렀는지만 기록 (앱은 아무것도 누르지 않음)
  window.__fmClick = { t: '', at: 0 };
  document.addEventListener('click', function (ev) {
    var c = ev.target && ev.target.closest ? (ev.target.closest('button,a,[role=button]') || ev.target) : ev.target;
    window.__fmClick = { t: c ? txt(c).slice(0, 20) : '', at: Date.now() };
  }, true);

  var st = document.createElement('style');
  st.textContent =
    '.__fmhl{outline:5px solid #ff1744 !important;outline-offset:3px !important;' +
    'animation:__fmp .9s infinite !important}' +
    '@keyframes __fmp{50%{outline-color:#ffc400}}';
  (document.head || document.documentElement).appendChild(st);
})();
