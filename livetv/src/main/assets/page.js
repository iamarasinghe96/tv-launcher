// Runs inside peomobile.com's own pages, in the app's browser view. It only does what
// the signed-in site itself does: reads the channel rows, opens a channel's page,
// types the sign-in the owner saved. The app reads results by polling window.__tv.
(function () {
  if (window.__tv && window.__tv.v === 1) return;
  var SCREEN = 'https://screen.peotv.lk';
  var TENANT = '100101118';
  var tv = window.__tv = { v: 1, list: { status: 'idle' }, login: { status: 'idle' } };

  function read(key) {
    try { return JSON.parse(localStorage.getItem(key)); } catch (e) { return null; }
  }
  function sleep(ms) { return new Promise(function (r) { setTimeout(r, ms); }); }
  async function until(test, ms) {
    for (var end = Date.now() + ms; Date.now() < end;) {
      var v = test();
      if (v) return v;
      await sleep(200);
    }
    return null;
  }

  function token() { return (read('derana-plus-auth-tokens') || {}).accessToken || null; }
  function expiry(jwt) {
    try {
      var part = jwt.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
      return JSON.parse(atob(part)).exp * 1000;
    } catch (e) { return Infinity; }
  }
  function profile() {
    var d = read('derana-plus-user-data') || {};
    return (d.profiles || []).filter(function (p) { return p.id === d.currentProfile; })[0] || null;
  }
  function userId() {
    var id = Number(String(localStorage.getItem('derana-plus-user-id') || '').replace(/"/g, ''));
    return id > 0 ? id : null;
  }
  // The age rating the site itself asks with for the chosen profile.
  function rating() {
    var p = profile();
    if (p && typeof p.age === 'number') return p.age < 7 ? 'G' : p.age <= 13 ? 'PG_13' : p.age <= 18 ? 'R' : 'NC_17';
    return p && p.maturityLevel === 'ADULT' ? 'NC_17' : 'G';
  }

  async function get(path) {
    // The site renews its own pass; wait for a fresh one rather than sending an old one.
    await until(function () { var t = token(); return t && expiry(t) > Date.now() + 5000; }, 12000);
    var r = await fetch(SCREEN + path, {
      cache: 'no-store',
      headers: { Accept: 'application/json', Tenant: TENANT, Authorization: 'Bearer ' + token() }
    });
    if (!r.ok) throw new Error('PEO answered ' + r.status);
    return r.json();
  }

  function packageId(x) {
    if (x == null) return null;
    if (typeof x !== 'object') return Number(x) || 0;
    var id = x.id != null ? x.id : x.packageId != null ? x.packageId : x.clientPackageId;
    if (id != null && typeof id === 'object') id = id.id;
    if (id == null && x.payToWatchClientPackageId != null) return packageId(x.payToWatchClientPackageId);
    return id == null ? null : Number(id);
  }
  // Same rule as the site: open to all, in the account's package, or bought.
  function free(m, pay) {
    var mon = m.monetization;
    if (!mon) return true;
    var inPack = (mon.freeClientPackage || []).map(packageId);
    var paid = (mon.payToWatchPackageResDTOS || mon.payToWatchPackageResDTOs || [])
      .map(function (p) { return packageId(p.payToWatchClientPackageId != null ? p.payToWatchClientPackageId : p); });
    if (!inPack.length && !paid.length) return true;
    if (inPack.some(function (id) { return !id; })) return true;
    if (!pay) return true; // package unknown: keep it, the site decides when it's opened
    var mine = pay.currentPackage && Number(pay.currentPackage.id);
    if (mine && inPack.indexOf(mine) >= 0 && paid.indexOf(mine) < 0) return true;
    return (pay.mediaEntitlements || []).some(function (e) {
      return (Number(e.mediaId) === Number(m.id) || (e.slug && e.slug === m.slug)) &&
        (!e.expiresAt || Date.parse(e.expiresAt) > Date.now());
    });
  }
  function isLive(m) {
    return m && m.slug && /^(LIVE_CHANNELS?|LIVE|CHANNELS?)$/i.test(m.mediaType || '');
  }

  tv.discover = async function () {
    if (tv.list.status === 'working') return;
    tv.list = { status: 'working' };
    try {
      var common = 'orientation=PORTRAIT&mr=' + rating() + (userId() ? '&userId=' + userId() : '');
      var screens = (await get('/screen')).sort(function (a, b) { return (a.seqNo || 0) - (b.seqNo || 0); });
      var row = null, others = [], failed = 0;
      for (var s = 0; s < screens.length && !row; s++) {
        for (var p = 0; p < 6 && !row; p++) {
          var cats;
          try {
            cats = (await get('/screen/' + screens[s].id + '?' + common + '&sliderOrientation=LANDSCAPE&maxSliderGraphics=1&page=' + p +
              '&size=20&maxMediaPerCategory=50&includeMonetization=true&withMonetization=true&monetization=true')).categories || {};
          } catch (e) { failed++; break; }
          var content = cats.content || [];
          content.forEach(function (c) {
            if (/local\s*variety/i.test(c.name || '')) row = row || c;
            else others = others.concat(c.mediaList || []);
          });
          if (content.length < 20) break;
        }
      }
      var media = row ? (row.mediaList || []).slice() : others;
      if (row) {
        // The row on the home page is only its first few; the rest come in pages, as when you scroll it.
        var seen = {}; media.forEach(function (m) { seen[m.id] = 1; });
        for (var n = 0; n < 15; n++) {
          var more;
          try { more = await get('/screen/category/' + row.id + '/media?' + common + '&page=' + n + '&size=20'); } catch (e) { break; }
          var got = more.content || [];
          got.forEach(function (m) { if (!seen[m.id]) { seen[m.id] = 1; media.push(m); } });
          if ((!got.length && n > 0) || (more.totalElements && media.length >= more.totalElements)) break;
        }
      } else if (failed && !others.length) throw new Error('PEO didn\'t send the channel rows');
      var pay = await until(function () { return read('derana-plus-payment-details'); }, 8000);
      var bySlug = {}, channels = [], locked = 0;
      media.filter(isLive).forEach(function (m) {
        if (bySlug[m.slug]) return;
        bySlug[m.slug] = 1;
        if (!free(m, pay)) { locked++; return; }
        var t = m.title && typeof m.title === 'object' ? m.title.titleEn : m.title;
        channels.push({ slug: m.slug, name: String(t || m.name || m.slug), logo: m.posterTitleUrl || m.posterUrl || '' });
      });
      tv.list = { status: 'done', row: !!row, channels: channels, locked: locked };
    } catch (e) {
      tv.list = { status: 'error', message: String(e && e.message || e) };
    }
  };

  // Opens a channel without reloading the whole site when it can, which is much quicker on a TV.
  tv.open = function (slug) {
    var path = '/watch/live/' + encodeURIComponent(slug);
    var router = window.next && window.next.router;
    if (router && router.push && document.querySelector('video, main, nav')) router.push(path);
    else location.assign(path);
  };

  function type(input, value) {
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(input, value);
    input.dispatchEvent(new Event('input', { bubbles: true }));
    input.dispatchEvent(new Event('change', { bubbles: true }));
  }
  function press(input) {
    var b = input.form && input.form.querySelector('button[type=submit]');
    if (b) b.click();
  }
  var REFUSED = /Invalid mobile number|Account not found|Account Suspended|Sign in failed|Verification required/i;
  function refused() { var m = REFUSED.exec(document.body.innerText); return m && m[0]; }

  tv.signIn = async function (user, pass) {
    if (tv.login.status === 'working') return;
    tv.login = { status: 'working' };
    function fail(why) { tv.login = { status: 'error', message: why }; }
    var id = await until(function () { return document.getElementById('identifier'); }, 15000);
    if (!id) return fail('PEO\'s sign-in page didn\'t open.');
    await sleep(600); // let the page finish waking up, or it wipes what's typed
    type(id, user); await sleep(150); press(id);
    var pw = await until(function () { return document.getElementById('password') || refused(); }, 20000);
    if (!pw || typeof pw === 'string') return fail(pw || 'PEO didn\'t answer.');
    type(pw, pass); await sleep(150); press(pw);
    var end = await until(function () { return token() || (/Sign in failed|Account Suspended/i.exec(document.body.innerText) || [])[0]; }, 20000);
    if (token()) tv.login = { status: 'done' };
    else fail(end || 'PEO didn\'t answer.');
  };

  // Picks who's watching, like the site's own chooser: a PIN is asked for where the site asks.
  tv.choose = function (id, pin) {
    var d = read('derana-plus-user-data') || {};
    var p = (d.profiles || []).filter(function (x) { return x.id === id; })[0];
    if (!p || (p.primary && p.pin && p.pin !== pin)) return false;
    d.currentProfile = id;
    localStorage.setItem('derana-plus-user-data', JSON.stringify(d));
    location.replace('/');
    return true;
  };

  // Moving around the site's own pages (enter a code, make a profile) with the remote.
  function targets() {
    return [].slice.call(document.querySelectorAll('a[href],button,input,select,[role=button],[tabindex="0"],.cursor-pointer')).filter(function (e) {
      var r = e.getBoundingClientRect();
      return !e.disabled && r.width > 8 && r.height > 8 && getComputedStyle(e).visibility !== 'hidden' &&
        !e.closest('nav') && !e.closest('footer');
    });
  }
  tv.move = function (dir) {
    var all = targets(), cur = document.activeElement;
    if (all.indexOf(cur) < 0) { if (all[0]) focus(all[0]); return; }
    var a = cur.getBoundingClientRect(), best = null, score = Infinity;
    all.forEach(function (e) {
      if (e === cur) return;
      var b = e.getBoundingClientRect();
      var dx = (b.left + b.right - a.left - a.right) / 2, dy = (b.top + b.bottom - a.top - a.bottom) / 2;
      var along = dir === 'left' ? -dx : dir === 'right' ? dx : dir === 'up' ? -dy : dy;
      var across = Math.abs(dir === 'left' || dir === 'right' ? dy : dx);
      if (along > 4 && along + across * 2 < score) { best = e; score = along + across * 2; }
    });
    if (best) focus(best);
  };
  function focus(e) { if (e.tabIndex < 0) e.tabIndex = 0; e.focus(); e.scrollIntoView({ block: 'center' }); }
  // Presses the highlighted item; for a text box, answers with its label so the app can ask for the text.
  tv.press = function () {
    var e = document.activeElement;
    if (!e || e === document.body) { tv.move('down'); return null; }
    if (e.tagName === 'INPUT' && !/^(checkbox|radio|submit|button)$/.test(e.type))
      return { label: e.placeholder || e.getAttribute('aria-label') || '', secret: e.type === 'password' };
    e.click();
    return null;
  };
  tv.type = function (text) { if (document.activeElement.tagName === 'INPUT') type(document.activeElement, text); };

  tv.state = function () {
    var v = [].slice.call(document.querySelectorAll('video')).sort(function (a, b) { return b.clientWidth - a.clientWidth; })[0];
    var watching = location.pathname.indexOf('/watch/live/') === 0;
    // The site's own notice, e.g. too many screens at once. It stops the picture, so leave it stopped.
    var notice = document.querySelector('[role=alertdialog]');
    if (watching && v && !notice) {
      if (v.paused && v.readyState >= 2) v.play().catch(function () {});
      if (v.muted || v.volume < 1) { v.muted = false; v.volume = 1; }
    }
    if (!document.getElementById('__tvcss') && document.head) {
      var s = document.createElement('style');
      s.id = '__tvcss';
      // While a channel plays: just the picture, edge to edge. The player's buttons need a mouse.
      s.textContent = ':focus{outline:4px solid #ffd54a!important;outline-offset:3px!important}' +
        '.__tvfull body,.__tvfull body *{visibility:hidden!important}' +
        '.__tvfull *{transform:none!important;filter:none!important;backdrop-filter:none!important;contain:none!important}' +
        '.__tvfull body video{visibility:visible!important;position:fixed!important;inset:0!important;' +
        'width:100vw!important;height:100vh!important;object-fit:contain!important;background:#000}' +
        '.__tvfull,.__tvfull body{background:#000!important;overflow:hidden!important}';
      document.head.appendChild(s);
    }
    document.documentElement.classList.toggle('__tvfull', watching && !!v && v.readyState >= 2 && !notice);
    return {
      stale: !!tv.stale,
      ready: /(^|\.)peomobile\.com$/.test(location.hostname) && document.readyState !== 'loading' && !!document.body,
      path: location.pathname,
      signedIn: !!token(),
      profile: !!profile(),
      profiles: ((read('derana-plus-user-data') || {}).profiles || []).map(function (p) {
        return { id: p.id, name: p.name || 'Profile', pin: !!(p.primary && p.pin) };
      }),
      time: v ? v.currentTime : -1,
      playing: !!(v && v.readyState >= 3 && !v.paused),
      notice: notice ? notice.innerText.replace(/\s+/g, ' ').slice(0, 400) : '',
      list: tv.list,
      login: tv.login
    };
  };
})();
