/* ArsNova Agens landing page — interactions (no dependencies) */
(function () {
  'use strict';
  const $ = (s, r) => (r || document).querySelector(s);
  const $$ = (s, r) => Array.from((r || document).querySelectorAll(s));
  const reduceMotion = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;

  /* ---------- nav: scrolled state + mobile menu ---------- */
  const nav = $('#nav'), burger = $('#burger'), navLinks = $('#navLinks');
  const onScroll = () => nav.classList.toggle('scrolled', window.scrollY > 24);
  onScroll(); window.addEventListener('scroll', onScroll, { passive: true });
  burger.addEventListener('click', () => {
    const open = nav.classList.toggle('open');
    burger.setAttribute('aria-expanded', open ? 'true' : 'false');
  });
  navLinks.addEventListener('click', (e) => { if (e.target.tagName === 'A') { nav.classList.remove('open'); burger.setAttribute('aria-expanded', 'false'); } });

  /* ---------- scroll spy ---------- */
  const spyLinks = $$('#navLinks a');
  const spyMap = new Map(spyLinks.map((a) => [a.getAttribute('href').slice(1), a]));
  const spySections = Array.from(spyMap.keys()).map((id) => document.getElementById(id)).filter(Boolean);
  if ('IntersectionObserver' in window && spySections.length) {
    const spy = new IntersectionObserver((entries) => {
      entries.forEach((en) => {
        if (!en.isIntersecting) return;
        spyLinks.forEach((a) => a.classList.remove('active'));
        const a = spyMap.get(en.target.id); if (a) a.classList.add('active');
      });
    }, { rootMargin: '-45% 0px -50% 0px', threshold: 0 });
    spySections.forEach((s) => spy.observe(s));
  }

  /* ---------- reveal on scroll + count-up ---------- */
  const counters = $$('[data-count]');
  const runCounter = (el) => {
    if (el._done) return; el._done = true;
    const target = parseInt(el.dataset.count, 10) || 0;
    if (reduceMotion) { el.textContent = String(target); return; }
    const t0 = performance.now(), dur = 1100;
    const step = (now) => {
      const p = Math.min(1, (now - t0) / dur), e = 1 - Math.pow(1 - p, 3);
      el.textContent = String(Math.round(target * e));
      if (p < 1) requestAnimationFrame(step);
    };
    requestAnimationFrame(step);
  };
  if ('IntersectionObserver' in window) {
    const ro = new IntersectionObserver((entries) => {
      entries.forEach((en) => {
        if (en.isIntersecting) { en.target.classList.add('in'); ro.unobserve(en.target); }
        if (en.target.hasAttribute && en.target.hasAttribute('data-count')) runCounter(en.target);
      });
    }, { rootMargin: '0px 0px -8% 0px', threshold: 0.08 });
    $$('[data-reveal]').forEach((el, i) => { el.style.transitionDelay = Math.min(i % 6, 5) * 45 + 'ms'; ro.observe(el); });
    counters.forEach((el) => ro.observe(el));
  } else {
    $$('[data-reveal]').forEach((el) => el.classList.add('in'));
    counters.forEach(runCounter);
  }
  // safety: anything already in view at load gets .in even if observer timing is odd
  setTimeout(() => $$('[data-reveal]').forEach((el) => { const r = el.getBoundingClientRect(); if (r.top < innerHeight * 0.95) el.classList.add('in'); }), 300);

  /* ---------- hero embers canvas ---------- */
  const cv = $('#embers');
  if (cv && !reduceMotion) {
    const ctx = cv.getContext('2d');
    let W = 0, H = 0, raf = 0, visible = true, DPR = Math.min(2, window.devicePixelRatio || 1);
    const N = 64, P = [];
    const rnd = (i) => { const x = Math.sin(i * 127.1 + 311.7) * 43758.5453; return x - Math.floor(x); };
    for (let i = 0; i < N; i++) P.push({ x: rnd(i * 3.1 + 1), y: rnd(i * 7.7 + 2), s: 0.5 + rnd(i * 1.3) * 1.6, v: 0.02 + rnd(i * 5.5) * 0.055, ph: rnd(i * 9.1) * 6.28, a: 0.25 + rnd(i * 2.2) * 0.55 });
    const size = () => { W = cv.clientWidth; H = cv.clientHeight; cv.width = Math.round(W * DPR); cv.height = Math.round(H * DPR); };
    size(); window.addEventListener('resize', size);
    const t0 = performance.now();
    const draw = (now) => {
      raf = 0; if (!visible) return;
      const t = (now - t0) / 1000;
      ctx.setTransform(DPR, 0, 0, DPR, 0, 0);
      ctx.clearRect(0, 0, W, H);
      for (let i = 0; i < N; i++) {
        const p = P[i];
        const u = ((p.y - t * p.v) % 1 + 1) % 1;              // rise from bottom (0) to top (1)
        const y = H - u * (H + 40);
        const conv = Math.pow(u, 1.6);
        const x = (p.x * W) * (1 - conv * 0.55) + (W * 0.56) * (conv * 0.55) + Math.sin(t * 0.6 + p.ph) * 22 * (1 - u * 0.5);
        const alpha = p.a * Math.sin(Math.PI * Math.min(1, u * 1.05)) * (0.6 + 0.4 * Math.sin(t * 1.6 + p.ph));
        if (alpha <= 0.01) continue;
        const r = p.s * (1 - u * 0.35);
        const g = ctx.createRadialGradient(x, y, 0, x, y, r * 5);
        g.addColorStop(0, 'rgba(255,190,110,' + (alpha * 0.95).toFixed(3) + ')');
        g.addColorStop(0.35, 'rgba(255,120,45,' + (alpha * 0.45).toFixed(3) + ')');
        g.addColorStop(1, 'rgba(255,90,30,0)');
        ctx.fillStyle = g; ctx.beginPath(); ctx.arc(x, y, r * 5, 0, 6.2832); ctx.fill();
      }
      raf = requestAnimationFrame(draw);
    };
    const kick = () => { if (!raf && visible) raf = requestAnimationFrame(draw); };
    if ('IntersectionObserver' in window) {
      new IntersectionObserver((en) => { visible = en[0].isIntersecting; if (visible) kick(); }, { threshold: 0 }).observe(cv);
    }
    document.addEventListener('visibilitychange', () => { if (!document.hidden) kick(); });
    kick();
  }

  /* ---------- plugin package explorer ---------- */
  const grid = $('#pkGrid'), detail = $('#pkDetail');
  const GROUP_COLOR = { teal: 'var(--teal)', ember: 'var(--ember2)', gold: 'var(--gold)', violet: 'var(--violet)', hot: 'var(--ember)' };
  function showPkg(p) {
    if (!detail) return;
    const col = GROUP_COLOR[p.g] || 'var(--ember2)';
    const tools = p.tools && p.tools.length
      ? '<div class="tools">' + p.tools.map((t) => '<i>' + t + '</i>').join('') + '</div>'
      : '<div class="tools"><i>声明式设置节 / 提示词 / 技能</i></div>';
    detail.innerHTML =
      '<div class="row"><span class="id" style="color:' + col + '">PACKAGE · ' + p.id.toUpperCase() + '</span>' +
      '<h4>' + p.zh + '</h4><span class="cnt">' + (p.tools ? p.tools.length : 0) + ' 个工具 · assets/pkgdex/' + (p.dex || p.id) + '.dex</span></div>' +
      '<p>' + p.note + '</p>' + tools;
  }
  if (grid && detail && window.fetch) {
    fetch('assets/site/packages.json').then((r) => r.json()).then((pkgs) => {
      pkgs.forEach((p) => {
        const b = document.createElement('button');
        b.type = 'button'; b.className = 'pk'; b.textContent = p.id; b.dataset.id = p.id;
        b.title = p.zh + ' · ' + (p.tools ? p.tools.length : 0) + ' 个工具';
        b.addEventListener('click', () => {
          $$('.pk.sel', grid).forEach((x) => x.classList.remove('sel'));
          b.classList.add('sel'); showPkg(p);
        });
        grid.appendChild(b);
      });
      const more = document.createElement('div'); more.className = 'pk more'; more.textContent = '+ 你的插件'; grid.appendChild(more);
      const first = grid.querySelector('.pk[data-id="vdisplay"]') || grid.querySelector('.pk');
      if (first) { first.classList.add('sel'); showPkg(pkgs.find((x) => x.id === first.dataset.id) || pkgs[0]); }
    }).catch(() => {});
  }

  /* ---------- terminal card: staged reveal when scrolled into view ---------- */
  const termCard = $('#termCard');
  if (termCard) {
    const go = () => termCard.classList.add('go');
    if (reduceMotion || !('IntersectionObserver' in window)) termCard.classList.add('go', 'no-anim');
    else new IntersectionObserver((en, obs) => { if (en[0].isIntersecting) { go(); obs.disconnect(); } }, { threshold: 0.35 }).observe(termCard);
  }

  /* ---------- 3D demo: load on click ---------- */
  const loadBtn = $('#demo3dLoad'), ph = $('#demo3dPh'), shell = $('#demo3dShell');
  function load3d() {
    if (!shell || shell.querySelector('iframe')) return;
    const f = document.createElement('iframe');
    f.src = 'assets/site/arsnova-3d.html';
    f.title = 'ArsNova Agens 3D 互动演示：29 包星系 / 生态汇流 / 分层手机';
    f.setAttribute('loading', 'lazy');
    f.allow = 'fullscreen';
    shell.appendChild(f);
    if (ph) ph.remove();
  }
  if (loadBtn) {
    loadBtn.addEventListener('click', load3d);
    loadBtn.addEventListener('keydown', (e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); load3d(); } });
  }
})();
