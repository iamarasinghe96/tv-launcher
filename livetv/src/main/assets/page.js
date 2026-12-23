// Runs inside peomobile.com's own pages, in the app's browser view. It only does what
// the signed-in site itself does: reads the channel rows, opens a channel's page,
// types the sign-in the owner saved. The app reads results by polling window.__tv.
(function () {
  if (window.__tv && window.__tv.v === 1) return;
  var SCREEN = 'https://screen.peotv.lk';
  var CONTENT = 'https://content.peotv.lk';
  var TENANT = '100101118';
  var tv = window.__tv = { v: 1, held: false, before: null, asked: null, list: { status: 'idle' }, login: { status: 'idle' } };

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

  function platform() {
    var t = String((read('derana-plus-device-info') || {}).deviceType || '').toLowerCase();
    return /^(ios|android|web)$/.test(t) ? t : 'android';
  }
  function headers() {
    return { Accept: 'application/json', 'X-Tenant-Id': TENANT, 'X-Platform': platform(), Authorization: 'Bearer ' + token() };
  }

  async function get(url) {
    // The site renews its own pass; wait for a fresh one rather than sending an old one.
    await until(function () { var t = token(); return t && expiry(t) > Date.now() + 5000; }, 12000);
    var r = await fetch(url, { cache: 'no-store', headers: headers() });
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
  // The see-through picture with the channel's logo; failing that, its ordinary picture.
  function logo(m) {
    var p = (Array.isArray(m.posters) ? m.posters : []).filter(function (x) { return x && x.caption === 'TITLE_POSTER'; })[0] || {};
    return m.posterTitleUrl || p.cdnUrl || p.sourceUrl || m.posterUrl || '';
  }
  function isLive(m) {
    return m && m.slug && /^(LIVE_CHANNELS?|LIVE|CHANNELS?)$/i.test(m.mediaType || '');
  }

  tv.discover = async function () {
    if (tv.list.status === 'working') return;
    tv.list = { status: 'working' };
    try {
      var common = 'orientation=PORTRAIT&mr=' + rating() + (userId() ? '&userId=' + userId() : '');
      var screens = (await get(SCREEN + '/screen')).sort(function (a, b) { return (a.seqNo || 0) - (b.seqNo || 0); });
      var row = null, others = [], failed = 0;
      for (var s = 0; s < screens.length && !row; s++) {
        for (var p = 0; p < 6 && !row; p++) {
          var cats;
          try {
            cats = (await get(SCREEN + '/screen/' + screens[s].id + '?' + common + '&sliderOrientation=LANDSCAPE&maxSliderGraphics=1&page=' + p +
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
          try { more = await get(SCREEN + '/screen/category/' + row.id + '/media?' + common + '&page=' + n + '&size=20'); } catch (e) { break; }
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
        channels.push({ slug: m.slug, name: String(t || m.name || m.slug), logo: logo(m) });
      });
      tv.list = { status: 'done', row: !!row, channels: channels, locked: locked };
    } catch (e) {
      tv.list = { status: 'error', message: String(e && e.message || e) };
    }
  };

  // ---- Quick channel changes ----
  // Opening a channel starts with questions to PEO about what it is. The answers for the channels
  // above and below are fetched while you watch, and handed over when the page asks.
  // What the account may watch isn't kept: the page still asks PEO that every time.
  // The neighbours' video itself isn't opened: PEO counts streams, and a TV can't decode three at once.
  var early = {}, KEEP = 5 * 60000;
  function detailsUrl(slug) {
    return CONTENT + '/api/content-details/by-slug/' + encodeURIComponent(slug) + (userId() ? '/' + userId() : '') + '?mr=' + rating();
  }
  var realFetch = window.fetch;
  window.fetch = function (input, init) {
    var hit = typeof input === 'string' && (!init || !init.method || init.method === 'GET') && early[input];
    if (hit && Date.now() - hit.at < KEEP) {
      return hit.answer.then(function (r) { return r ? r.clone() : realFetch.call(window, input, init); });
    }
    return realFetch.apply(window, arguments);
  };
  function fetchEarly(slug) {
    keep(CONTENT + '/api/content-details/TvShow/' + encodeURIComponent(slug) + '/1/episodes?page=0&size=50&mr=' + rating());
    return keep(detailsUrl(slug));
  }
  function keep(url) {
    var old = early[url];
    if (old && Date.now() - old.at < KEEP - 30000) return old.answer;
    var item = early[url] = {
      at: Date.now(),
      answer: realFetch.call(window, url, { cache: 'no-store', headers: headers() })
        .then(function (r) { return r.ok ? r : null; }, function () { return null; })
    };
    item.answer.then(function (r) { if (!r && early[url] === item) delete early[url]; });
    return item.answer;
  }
  tv.warm = function (slugs) {
    if (!token() || expiry(token()) < Date.now() + 5000) return;
    var router = window.next && window.next.router;
    if (router && router.prefetch) router.prefetch('/help', { kind: 'full' });
    slugs.filter(Boolean).forEach(function (slug) {
      fetchEarly(slug);
      if (router && router.prefetch) router.prefetch('/watch/live/' + encodeURIComponent(slug), { kind: 'full' });
    });
  };

  // ---- Rewind: PEO's programme guide, with the shows that can be played again ----
  var guides = {};
  tv.guide = async function (slug) {
    var g = guides[slug];
    if (g && (g.status === 'working' || (g.status === 'done' && Date.now() - g.at < KEEP))) return;
    guides[slug] = { status: 'working' };
    try {
      var data = await get(CONTENT + '/live-channels/' + encodeURIComponent(slug) + '/epg/window');
      var days = {};
      [data.databaseSchedules, data.upcomingSchedules].forEach(function (part) {
        Object.keys(part || {}).forEach(function (day) {
          (Array.isArray(part[day]) ? part[day] : []).forEach(function (e) {
            if (!e || !e.title || !e.startDateTime || !e.endDateTime) return;
            function link(k) { return e[k + 'Url'] || e[k + 'URL'] || ''; }
            // PEO's times are Sri Lanka's clock marked as if they were UTC.
            var from = String(e.startDateTime), to = String(e.endDateTime);
            (days[day] = days[day] || {})[from + e.title] = {
              id: e.id != null ? e.id : e.externalProgramId, title: String(e.title), about: e.synopsis || '',
              from: from.slice(11, 16), to: to.slice(11, 16),
              start: new Date(from).getTime() - 19800000, end: new Date(to).getTime() - 19800000,
              picture: e.posterUrl || '', cdn: link('cdn'), hls: link('hls'), dash: link('dash')
            };
          });
        });
      });
      guides[slug] = {
        status: 'done', at: Date.now(),
        days: Object.keys(days).sort().map(function (d) {
          return { day: d, shows: Object.keys(days[d]).map(function (k) { return days[d][k]; }).sort(function (a, b) { return a.start - b.start; }) };
        })
      };
    } catch (e) {
      guides[slug] = { status: 'error', message: String(e && e.message || e) };
    }
  };
  // The app's copy leaves the links out, and says which shows can be played.
  tv.guideFor = function (slug) {
    var g = guides[slug];
    if (!g || g.status !== 'done') return g || { status: 'idle' };
    return { status: 'done', days: g.days.map(function (d) {
      return { day: d.day, shows: d.shows.map(function (p) {
        return { title: p.title, from: p.from, to: p.to, start: p.start, end: p.end, picture: p.picture, playable: !!(p.cdn || p.dash || p.hls) };
      }) };
    }) };
  };
  function streamKey(url) {
    var parts = String(url || '').split(/[?#]/)[0].split('/').filter(Boolean);
    var n = parts.findIndex(function (x) { return /^(manifest\.mpd|manifest\.m3u8|master\.m3u8)$/i.test(x); });
    if (n < 1) return null;
    var k = parts[/^(hls|dash|drm-hls|drm-dash)$/i.test(parts[n - 1]) ? n - 2 : n - 1];
    return k ? k.replace(/-(hls|dash)$/i, '') : null;
  }
  // Opens a past show in PEO's own programme player, the way a click in its guide does.
  tv.playShow = async function (slug, day, index) {
    var g = guides[slug];
    var d = g && g.days && g.days.filter(function (x) { return x.day === day; })[0];
    var p = d && d.shows[index];
    if (!p) return;
    var ch = {};
    try { var r = await fetchEarly(slug); if (r) ch = await r.clone().json(); } catch (e) {}
    var q = new URLSearchParams({ url: p.cdn || p.dash || p.hls, title: p.title, contentId: String(p.id != null ? p.id : 'epg-program-' + p.start) });
    if (p.about) q.set('description', p.about);
    if (p.hls) q.set('hlsUrl', p.hls);
    if (p.dash) q.set('dashUrl', p.dash);
    q.set('drmEnabled', String(!!ch.drmEnabled));
    var key = streamKey(ch.cdnUrl || ch.dashUrl || ch.hlsUrl || ch.videoUrl);
    if (key) q.set('drmStreamKey', key);
    // The site keeps a channel playing underneath while you stay on its player pages, so step out
    // of them first. Otherwise the channel and the show both play, and both use a stream.
    var ask = tv.asked = {};
    if (/^\/watch\/live\//.test(location.pathname) && document.querySelector('video')) {
      go('/help');
      await until(function () { return tv.asked !== ask || !document.querySelector('video'); }, 6000);
    }
    if (tv.asked === ask) go('/watch/program?' + q);
  };
  function picture() {
    return [].slice.call(document.querySelectorAll('video')).sort(function (a, b) { return b.clientWidth - a.clientWidth; })[0];
  }
  // Back and forward in a past show, and pause.
  tv.skip = function (seconds) {
    var v = picture();
    if (!v || !isFinite(v.duration)) return null;
    v.currentTime = Math.max(0, Math.min(v.duration - 2, v.currentTime + seconds));
    return [Math.round(v.currentTime), Math.round(v.duration)];
  };
  tv.pause = function () {
    var v = picture();
    if (!v) return;
    tv.held = !v.paused;
    if (tv.held) v.pause(); else v.play().catch(function () {});
  };

  // Opens a channel without reloading the whole site when it can, which is much quicker on a TV.
  tv.open = function (slug) {
    tv.asked = null;
    go('/watch/live/' + encodeURIComponent(slug));
  };
  function go(path) {
    tv.held = false;
    tv.before = (picture() || {}).currentSrc || tv.before; // the old channel lingers a moment; it isn't the new one
    var router = window.next && window.next.router;
    if (router && router.push) router.push(path);
    else location.assign(path);
  }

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
    var v = picture();
    var watching = /^\/watch\/(live\/|program)/.test(location.pathname);
    // The site's own notice, e.g. too many screens at once. It stops the picture, so leave it stopped.
    var notice = document.querySelector('[role=alertdialog]');
    if (watching && v && !notice) {
      if (v.paused && !v.ended && !tv.held && v.readyState >= 2) v.play().catch(function () {});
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
      length: v && isFinite(v.duration) ? v.duration : 0,
      held: !!tv.held,
      ended: !!(v && v.ended),
      show: location.pathname === '/watch/program' ? new URLSearchParams(location.search).get('title') : '',
      playing: !!(v && v.readyState >= 3 && !v.paused && v.currentSrc !== tv.before),
      notice: notice ? notice.innerText.replace(/\s+/g, ' ').slice(0, 400) : '',
      list: tv.list,
      login: tv.login
    };
  };
})();
