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
  var early = {}, KEEP = 30 * 60000, GUIDE_KEEP = 5 * 60000;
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
      listEarly(slug).catch(function () {});
    });
  };

  // ---- Rewind: PEO's programme guide, with the shows that can be played again ----
  var guides = {};
  tv.guide = async function (slug) {
    var g = guides[slug];
    if (g && (g.status === 'working' || (g.status === 'done' && Date.now() - g.at < GUIDE_KEEP))) return;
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
    stopDirect();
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
    if (direct) return direct.video;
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

  // Opens a channel straight in our own player when it can, which is much quicker on a TV than
  // PEO's player page. For anything our player isn't sure about, PEO's page opens as before.
  tv.open = function (slug, pressed) {
    tv.asked = null;
    tv.held = false;
    var c = timing = { slug: slug, name: slug, press: pressed || Date.now(), open: Date.now(), own: true };
    var going = playDirect(slug), mine = turn;
    going.catch(function (e) {
      console.warn('[tv] direct', e);
      if (mine !== turn) return;
      c.why = String(e && e.message || e);
      usePeosPlayer(slug);
    });
  };
  function usePeosPlayer(slug) {
    if (timing) timing.own = false;
    stopDirect();
    go('/watch/live/' + encodeURIComponent(slug));
  }

  // ---- How long each step of a channel change takes ----
  // Kept on this TV only: times, sizes and channel names, nothing about the account.
  var timing = null;
  var STEPS = [
    ['button', 'After the button press', 'open'], ['details', 'Channel details', 'details'],
    ['qualities', 'List of qualities', 'qualities'], ['pieces', 'List of video pieces', 'pieces'],
    ['video', 'First video piece', 'video'], ['unpack', 'TV unpacks the piece', 'buffered'],
    ['check', 'Extra wait for screen check', 'check'], ['start', 'TV starts the picture', 'shown']
  ];
  function log() { return read('__tvlog2') || []; }
  function sec(ms) { return (ms / 1000).toFixed(1); }
  // The picture is on screen (or never came). Answers with one line for the on-screen timer.
  tv.shown = function (at, vpn, failed) {
    var c = timing;
    timing = null;
    if (!c) return '';
    var e = { at: at, name: c.name, total: at - c.press, own: c.own, vpn: !!vpn, failed: !!failed, why: c.why || '' };
    if (c.own && !failed && c.video) {
      // The steps as one line in time, so they add up to the total. The screen check runs beside
      // the video steps; only what it adds after the video is there counts as waiting.
      c.check = Math.max(c.buffered || c.video, c.allowed || 0);
      c.shown = at;
      var from = c.press;
      e.steps = {};
      STEPS.forEach(function (s) {
        var to = Math.max(from, Math.min(at, c[s[2]] || from));
        e.steps[s[0]] = to - from;
        from = to;
      });
      e.checkTook = c.allowed ? c.allowed - c.asked : 0;
      e.early = !!c.early; e.size = c.size; e.height = c.height; e.length = c.length;
      e.delay = c.delay; e.speed = c.took > 0 ? c.size * 8 / c.took / 1000 : 0;
    }
    localStorage.setItem('__tvlog2', JSON.stringify(log().concat(e).slice(-60)));
    if (failed) return '';
    if (!e.steps) return sec(e.total) + ' s   PEO\'s player';
    return sec(e.total) + ' s   ' + STEPS.filter(function (s) { return e.steps[s[0]] >= 50; }).map(function (s) { return s[0] + ' ' + sec(e.steps[s[0]]); }).join('   ') +
      '   ' + (e.height ? e.height + 'p' : '');
  };
  tv.clearTimes = function () { localStorage.removeItem('__tvlog2'); };
  // The "Loading times" screen: short enough to fit in one photo.
  tv.times = function () {
    function middle(a) { a = a.slice().sort(function (x, y) { return x - y; }); return a.length ? a[Math.floor(a.length / 2)] : 0; }
    function pad(t, n) { t = String(t); while (t.length < n) t += ' '; return t.slice(0, n); }
    function left(t, n) { t = String(t); while (t.length < n) t = ' ' + t; return t; }
    var all = log(), own = all.filter(function (e) { return e.steps; }), out = [];
    var peo = all.filter(function (e) { return !e.own && !e.failed; }), bad = all.filter(function (e) { return e.failed; });
    if (!all.length) return 'Nothing timed yet. Change channel a few times, then come back here.';
    if (own.length) {
      var typical = STEPS.map(function (s) { return middle(own.map(function (e) { return e.steps[s[0]]; })); });
      var worst = typical.indexOf(Math.max.apply(null, typical));
      out.push('Typical change: ' + sec(middle(own.map(function (e) { return e.total; }))) + ' s   (' + own.length + ' timed)', '');
      STEPS.forEach(function (s, i) { out.push(pad(s[1], 30) + left(sec(typical[i]), 5) + ' s' + (i === worst ? '   <- slowest' : '')); });
      out.push('', 'Screen check itself ' + sec(middle(own.map(function (e) { return e.checkTook; }))) + ' s,  reply delay ' +
        middle(own.map(function (e) { return Math.round(e.delay || 0); })) + ' ms,  speed ' +
        middle(own.map(function (e) { return e.speed || 0; })).toFixed(1) + ' Mbps',
        'Details ready early: ' + own.filter(function (e) { return e.early; }).length + ' of ' + own.length +
        ',  VPN on: ' + own.filter(function (e) { return e.vpn; }).length + ' of ' + own.length);
    }
    out.push('With PEO\'s player: ' + peo.length + (peo.length ? '  (' + sec(middle(peo.map(function (e) { return e.total; }))) + ' s, ' + peo[peo.length - 1].why.slice(0, 30) + ')' : '') + ',  failed: ' + bad.length);
    out.push('', 'Last ones:' + pad('', 10) + 'total ' + STEPS.map(function (s) { return left(s[0].slice(0, 5), 6); }).join(''));
    all.slice(-7).reverse().forEach(function (e) {
      out.push(pad(e.name, 19) + ' ' + left(sec(e.total), 5) + (e.steps ? STEPS.map(function (s) { return left(sec(e.steps[s[0]]), 6); }).join('') +
        '  ' + (e.height || '?') + 'p ' + (e.size / 1e6).toFixed(1) + 'MB/' + (e.length || 0).toFixed(0) + 's' : e.failed ? '  failed' : '  PEO\'s player'));
    });
    return out.join('\n');
  };

  // ---- Our own player ----
  // It keeps PEO's rules: it plays only what the account may watch, asks PEO for a place before
  // the picture starts, reports every 15 seconds like PEO's player, and stops when PEO says there
  // are too many screens. Channels with copy protection go to PEO's player.
  var STAT = 'https://stat.peotv.lk';
  var direct = null, lists = read('__tvlists') || {}, turn = 0;

  function streamOf(d) {
    var url = d.videoUrl || d.cdnUrl || d.hlsUrl || '';
    return !d.drmEnabled && /^https:\/\/[a-z0-9.-]+\.peotv\.lk\/.*\.m3u8(?:$|[?#])/i.test(url) ? url : null;
  }
  function report(d, more) {
    var dev = read('derana-plus-device-info') || {};
    var body = {
      tenantId: Number(TENANT), mediaId: d.id, mediaType: 'LIVE_CHANNEL', slug: d.slug, accountOwnerId: userId(),
      userId: (read('derana-plus-user-data') || {}).currentProfile || userId(), deviceId: dev.deviceId,
      deviceType: 'TV', interfaceType: 'WEB', watchTime: 0, lastWatchPosition: 0, totalDuration: 0, isCompleted: false
    };
    for (var k in more) body[k] = more[k];
    return body;
  }
  function post(path, d, body) {
    return realFetch.call(window, STAT + path + '?title=' + encodeURIComponent(d.name), {
      method: 'POST', cache: 'no-store', body: JSON.stringify(body),
      headers: { 'Content-Type': 'application/json', Accept: 'application/json', 'X-Tenant-Id': TENANT, 'X-Platform': platform() }
    });
  }
  // PEO's answer to "may this screen play?": null for yes, or its reason. No answer counts as yes, as on PEO's site.
  function mayPlay(d, more) {
    return post('/watch-sessions', d, report(d, more)).then(function (r) {
      if (r.status !== 409) return null;
      return r.json().catch(function () { return {}; }).then(function (c) {
        return c.message || 'PEO says too many screens are playing. Stop one of them first.';
      });
    }, function () { return null; });
  }
  function watched(p) {
    var t = Math.round(p.watched);
    p.watched = 0;
    return report(p.d, { watchTime: Math.max(1, t), lastWatchPosition: Math.floor(p.at), totalDuration: Math.max(1, Math.floor(p.at + 1)) });
  }

  function stopDirect() {
    var p = direct;
    direct = null;
    turn++;
    if (!p) return;
    clearInterval(p.beat);
    if (p.watched >= 0.5) {
      try {
        navigator.sendBeacon(STAT + '/common-stat?title=' + encodeURIComponent(p.d.name), new Blob([JSON.stringify(watched(p))], { type: 'application/json' }));
      } catch (e) {}
    }
    if (p.hls) p.hls.destroy();
    p.video.remove();
  }
  addEventListener('pagehide', stopDirect);

  // The site's own players would use a second stream. Leave their pages and wait until they're gone.
  async function clearSite() {
    if (location.pathname === '/help') return;
    if (/^\/watch\//.test(location.pathname)) {
      go('/help');
      await until(function () { return !document.querySelector('video:not(#__tvdirect)'); }, 6000);
    }
  }

  async function playDirect(slug) {
    stopDirect();
    var mine = turn, Hls = window.Hls;
    if (!Hls || !Hls.isSupported() || !token() || !userId() || !(read('derana-plus-device-info') || {}).deviceId) throw new Error('not ready');
    var video = document.createElement('video');
    video.id = '__tvdirect';
    video.autoplay = false;
    var p = direct = { slug: slug, video: video, watched: 0, at: 0, last: -1, stalls: 0, allowed: false, notice: '' };
    // Everything that can happen at the same time does: the site's page closing, and the channel's details.
    var gone = clearSite(), c = timing, waiting = early[detailsUrl(slug)];
    c.early = !!waiting && Date.now() - waiting.at > 300;
    var answer = await fetchEarly(slug);
    if (!answer) await until(function () { return expiry(token() || '') > Date.now() + 5000; }, 1500);
    if (!answer) answer = await realFetch.call(window, detailsUrl(slug), { cache: 'no-store', headers: headers() });
    if (mine !== turn) return;
    if (!answer.ok) throw new Error('PEO answered ' + answer.status);
    var d = await answer.clone().json();
    var url = streamOf(d), title = d.title && typeof d.title === 'object' ? d.title.titleEn : d.title;
    var item = { id: d.id, slug: d.slug || slug, monetization: d.monetizationResDTO || d.monetization };
    if (!url || d.id == null || !free(item, read('derana-plus-payment-details'))) throw new Error('protected or not supported');
    p.d = { id: d.id, slug: item.slug, name: String(title || slug) };
    c.name = p.d.name;
    await gone;
    if (mine !== turn) return;
    c.details = c.asked = Date.now();
    document.body.appendChild(video);

    // PEO is asked for a place while the stream gets ready; nothing shows until it has said yes.
    mayPlay(p.d).then(function (no) {
      if (mine !== turn) return;
      if (no) return refuse(p, no);
      p.allowed = true;
      c.allowed = Date.now();
      video.play().catch(function () {});
    });
    p.beat = setInterval(function () {
      if (mine !== turn || p.watched < 0.5) return;
      mayPlay(p.d, { watchTime: 0, lastWatchPosition: Math.floor(p.at), totalDuration: Math.floor(p.at + 1) }).then(function (no) {
        if (mine !== turn) return;
        if (no) return refuse(p, no);
        post('/common-stat', p.d, watched(p)).then(function (r) {
          if (r.status === 409 && mine === turn) refuse(p, 'PEO says too many screens are playing. Stop one of them first.');
        }, function () {});
      });
    }, 15000);
    video.addEventListener('timeupdate', function () {
      var t = video.currentTime, step = t - p.last;
      if (p.last >= 0 && step > 0 && step < 3) p.watched += step;
      p.last = p.at = t;
    });
    start(p, url, mine, c);
  }
  function refuse(p, why) {
    clearInterval(p.beat);
    if (p.hls) p.hls.destroy();
    p.hls = null;
    p.watched = 0;
    p.video.pause();
    p.notice = why;
  }

  function start(p, url, mine, c) {
    var Hls = window.Hls, video = p.video, repairs = 0;
    var speed = Number(localStorage.getItem('__tvspeed')) || 8e6;
    p.kept = p.kept !== false && !!freshList(url);
    var hls = p.hls = new Hls({
      enableWorker: true, lowLatencyMode: false, backBufferLength: 30, maxBufferLength: 30, autoStartLoad: false,
      capLevelToPlayerSize: false, startFragPrefetch: true,
      // Begin at the first picture of the piece. Beginning partway in makes the TV decode up to
      // 4 seconds of video that nobody sees before it can show anything.
      startOnSegmentBoundary: true, testBandwidth: false, abrEwmaDefaultEstimate: speed,
      pLoader: readyList(Hls.DefaultConfig.loader)
    });
    hls.on(Hls.Events.MANIFEST_PARSED, function () {
      // Top quality from the first moment if the internet is fast enough to fetch it quickly.
      // If not, the first seconds come smaller, and then it goes to the top.
      c.qualities = Date.now();
      var top = hls.levels.length - 1, first = top;
      while (first > 0 && hls.levels[first].bitrate * 2.5 > speed) first--;
      p.top = top;
      hls.startLevel = first;
      hls.startLoad(-1);
    });
    hls.on(Hls.Events.LEVEL_LOADED, function (e, x) {
      if (c.pieces) return;
      c.pieces = Date.now();
      c.delay = x.stats.loading.first - x.stats.loading.start;
    });
    hls.on(Hls.Events.FRAG_LOADED, function (e, x) {
      if (c.video || x.frag.type !== 'main' || x.frag.sn === 'initSegment') return;
      var st = x.frag.stats;
      c.video = Date.now();
      c.size = st.total || st.loaded;
      c.took = st.loading.end - st.loading.first;
      c.length = x.frag.duration;
      c.height = (hls.levels[x.frag.level] || {}).height;
    });
    hls.on(Hls.Events.FRAG_BUFFERED, function (e, x) {
      if (x.frag.type !== 'main' || x.frag.sn === 'initSegment') return;
      if (!c.buffered) c.buffered = Date.now();
      if (p.allowed && video.paused && !tv.held) video.play().catch(function () {});
      var est = hls.bandwidthEstimate;
      if (est > 0 && isFinite(est)) localStorage.setItem('__tvspeed', String(Math.round(est)));
      if (!p.settled) { p.settled = true; if (hls.levels.length > 1) hls.loadLevel = p.top; }
    });
    // Holding on to the top must never mean stop and start: after two stalls the quality follows the internet's speed.
    video.addEventListener('waiting', function () {
      if (p.watched < 3 && !p.stalls || mine !== turn || p.hls !== hls) return;
      if (++p.stalls >= 2) hls.loadLevel = -1;
    });
    hls.on(Hls.Events.ERROR, function (e, x) {
      if (mine !== turn) return;
      if (x.details === 'bufferStalledError' && ++p.stalls >= 2) hls.loadLevel = -1;
      // A quality list kept from earlier may be out of date: once more with a new one.
      if (p.kept && !p.watched && (x.fatal || /^level/.test(x.details))) {
        p.kept = false;
        dropList(url);
        hls.destroy();
        return start(p, url, mine, c);
      }
      if (!x.fatal) return;
      delete early[detailsUrl(p.slug)]; // the next try asks PEO again
      p.error = x.details + (x.response ? ' ' + x.response.code : '');
      if (x.type === Hls.ErrorTypes.MEDIA_ERROR && repairs++ < 2) return hls.recoverMediaError();
      // Refused or gone: PEO's own player shows why, or the app connects Surfshark.
      if (!p.watched && x.response && (x.response.code === 403 || x.response.code === 451)) { hls.destroy(); p.hls = null; return; }
      if (p.watched > 0 && repairs++ < 5) return setTimeout(function () { if (mine === turn) hls.startLoad(-1); }, 1500);
      usePeosPlayer(p.slug);
    });
    hls.loadSource(url);
    hls.attachMedia(video);
  }

  // A channel's first list (its qualities) is only a few lines and hardly ever changes, so it is
  // kept for the day, and the ones for the channels nearby are fetched ahead. No video is.
  var LIST_KEEP = 12 * 3600000;
  function freshList(url) {
    var hit = lists[url];
    return hit && Date.now() - hit.at < LIST_KEEP ? hit : null;
  }
  function saveLists() {
    var plain = {};
    // An address with a query could carry something personal; those stay in memory only.
    for (var u in lists) if (u.indexOf('?') < 0 && lists[u].text.indexOf('?') < 0 && freshList(u)) plain[u] = lists[u];
    try { localStorage.setItem('__tvlists', JSON.stringify(plain)); } catch (e) {}
  }
  function keepList(url, text) {
    if (!/#EXT-X-STREAM-INF/.test(text)) return;
    lists[url] = { at: Date.now(), text: text };
    saveLists();
  }
  function dropList(url) { delete lists[url]; saveLists(); }
  function readyList(Loader) {
    return function (config) {
      var real = new Loader(config);
      var plain = real.load.bind(real);
      real.load = function (context, cfg, on) {
        var hit = context.type === 'manifest' && freshList(context.url);
        if (!hit) {
          if (context.type !== 'manifest') return plain(context, cfg, on);
          var done = on.onSuccess, more = Object.assign({}, on);
          more.onSuccess = function (r) {
            if (typeof r.data === 'string' && r.url === context.url) keepList(context.url, r.data);
            return done.apply(this, arguments);
          };
          return plain(context, cfg, more);
        }
        var now = performance.now(), st = real.stats;
        st.loading.start = st.loading.first = st.loading.end = now;
        st.loaded = st.total = hit.text.length;
        setTimeout(function () { if (!st.aborted) on.onSuccess({ url: context.url, data: hit.text, code: 200 }, st, context, null); }, 0);
      };
      return real;
    };
  }
  async function listEarly(slug) {
    var r = await fetchEarly(slug), url = r && streamOf(await r.clone().json());
    if (!url || freshList(url)) return;
    var a = await realFetch.call(window, url, { cache: 'no-store' }), text = a.ok && a.url === url ? await a.text() : '';
    keepList(url, text);
  }

  function go(path) {
    tv.held = false;
    tv.before = (!direct && picture() || {}).currentSrc || tv.before; // the old channel lingers a moment; it isn't the new one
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
    var watching = !!direct || /^\/watch\/(live\/|program)/.test(location.pathname);
    if (direct) [].forEach.call(document.querySelectorAll('video:not(#__tvdirect)'), function (x) { if (!x.paused) x.pause(); });
    // Once the picture runs, swap the busy home page behind it for a quiet one.
    if (direct && direct.watched > 3 && location.pathname !== '/help' && !direct.moved && window.next && window.next.router) {
      direct.moved = true;
      window.next.router.push('/help');
    }
    // The site's own notice, e.g. too many screens at once. It stops the picture, so leave it stopped.
    var notice = !direct && document.querySelector('[role=alertdialog]');
    if (watching && v && !notice && !(direct && (!direct.allowed || direct.notice))) {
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
    document.documentElement.classList.toggle('__tvfull', watching && !!v && !notice);
    return {
      stale: !!tv.stale,
      ready: /(^|\.)peomobile\.com$/.test(location.hostname) && document.readyState !== 'loading' && !!document.body,
      path: direct ? '/watch/live/' + direct.slug : location.pathname,
      direct: direct ? (direct.error || direct.hls && direct.hls.levels.length && (direct.hls.levels[direct.hls.currentLevel] || {}).height + 'p' || 'starting') : '',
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
      notice: direct ? direct.notice : notice ? notice.innerText.replace(/\s+/g, ' ').slice(0, 400) : '',
      list: tv.list,
      login: tv.login
    };
  };
})();
