/* ==========================================================================
   MaterialSpeed — Clean Full-Test Client synced with Server Admin Config
   ========================================================================== */
(function () {
  'use strict';

  const state = {
    unit: localStorage.getItem('ms_unit') || 'mbps',
    unitManual: !!localStorage.getItem('ms_unit'),
    streams: 8,
    duration: 10,
    dlChunkMb: 32,
    running: false,
    phase: 'idle',
    progress: 0,
    liveMbps: 0,
    displayMbps: 0,
    sparkPoints: [],
    results: { ping: null, jitter: null, dlMbps: null, ulMbps: null },
    abortCtrl: null,
    activeXhrs: [],
    activeWorkers: []
  };

  const $ = (id) => document.getElementById(id);
  const heroCard = $('heroCard');
  const phaseLabel = $('phaseLabel');
  const configChip = $('configChip');
  const liveValue = $('liveValue');
  const liveUnit = $('liveUnit');
  const startBtn = $('startBtn');
  const ctaLabel = $('ctaLabel');
  const ctaIcon = $('ctaIcon');

  const gaugeTrack = $('gaugeTrack');
  const gaugeArc = $('gaugeArc');
  const gaugeTicks = $('gaugeTicks');
  const wavyCanvas = $('wavyCanvas');
  const sparkCanvas = $('sparkCanvas');

  const ICON_PLAY = '<svg viewBox="0 0 24 24"><path d="M8 5.14v14.72a1 1 0 0 0 1.53.85l11.24-7.36a1 1 0 0 0 0-1.7L9.53 4.29A1 1 0 0 0 8 5.14z"/></svg>';
  const ICON_STOP = '<svg viewBox="0 0 24 24"><rect x="6" y="6" width="12" height="12" rx="3"/></svg>';

  function unitLabel() {
    return state.unit === 'mbs' ? 'MB/s' : 'Mbps';
  }

  function formatSpeed(mbps) {
    if (mbps == null || !isFinite(mbps)) return '—';
    const v = state.unit === 'mbs' ? mbps / 8 : mbps;
    if (v >= 1000) return v.toFixed(0);
    if (v >= 10) return v.toFixed(1);
    return v.toFixed(2);
  }

  // ---------- GAUGE (0..10 Gbps non-linear scale) ----------
  const CX = 160, CY = 152, R = 118;
  const START_DEG = 150, END_DEG = 390;
  const STOPS = [0, 10, 50, 100, 250, 500, 1000, 2500, 10000];
  let gaugeLen = 0;

  function polar(cx, cy, r, deg) {
    const rad = (deg * Math.PI) / 180;
    return { x: cx + r * Math.cos(rad), y: cy + r * Math.sin(rad) };
  }

  function arcPath(cx, cy, r, a0, a1) {
    const s = polar(cx, cy, r, a0);
    const e = polar(cx, cy, r, a1);
    const large = a1 - a0 <= 180 ? 0 : 1;
    return `M ${s.x.toFixed(2)} ${s.y.toFixed(2)} A ${r} ${r} 0 ${large} 1 ${e.x.toFixed(2)} ${e.y.toFixed(2)}`;
  }

  function initGauge() {
    const d = arcPath(CX, CY, R, START_DEG, END_DEG);
    gaugeTrack.setAttribute('d', d);
    gaugeArc.setAttribute('d', d);
    gaugeLen = gaugeArc.getTotalLength();
    gaugeArc.style.strokeDasharray = gaugeLen;
    gaugeArc.style.strokeDashoffset = gaugeLen;

    gaugeTicks.innerHTML = '';
    STOPS.forEach((v, i) => {
      const deg = START_DEG + (i / (STOPS.length - 1)) * (END_DEG - START_DEG);
      const p = polar(CX, CY, R + 24, deg);
      const t = document.createElementNS('http://www.w3.org/2000/svg', 'text');
      t.setAttribute('x', p.x.toFixed(1));
      t.setAttribute('y', (p.y + 4).toFixed(1));
      t.textContent = v >= 1000 ? (v / 1000) + 'G' : String(v);
      gaugeTicks.appendChild(t);
    });
  }

  function speedToFrac(mbps) {
    if (mbps <= 0) return 0;
    for (let i = 0; i < STOPS.length - 1; i++) {
      if (mbps <= STOPS[i + 1]) {
        return (i + (mbps - STOPS[i]) / (STOPS[i + 1] - STOPS[i])) / (STOPS.length - 1);
      }
    }
    return 1;
  }

  function setGauge(mbps) {
    const f = Math.max(0, Math.min(1, speedToFrac(mbps)));
    gaugeArc.style.strokeDashoffset = (gaugeLen * (1 - f)).toFixed(2);
  }

  // ---------- M3 EXPRESSIVE WAVY PROGRESS INDICATOR ----------
  let wavePhase = 0;
  function drawWavy() {
    const dpr = window.devicePixelRatio || 1;
    const rect = wavyCanvas.getBoundingClientRect();
    if (!rect.width) return;
    if (wavyCanvas.width !== Math.round(rect.width * dpr)) {
      wavyCanvas.width = Math.round(rect.width * dpr);
      wavyCanvas.height = Math.round(24 * dpr);
    }
    const ctx = wavyCanvas.getContext('2d');
    ctx.save();
    ctx.scale(dpr, dpr);
    const w = rect.width;
    ctx.clearRect(0, 0, w, 24);

    const cs = getComputedStyle(document.documentElement);
    const trackCol = cs.getPropertyValue('--md-surface-container-highest').trim();
    const activeCol = state.phase === 'upload'
      ? cs.getPropertyValue('--md-tertiary').trim()
      : state.phase === 'ping'
        ? cs.getPropertyValue('--md-secondary').trim()
        : cs.getPropertyValue('--md-primary').trim();

    const midY = 12;
    const pad = 6;
    const usable = w - pad * 2;
    const activeW = usable * Math.max(0, Math.min(1, state.progress));

    // Flat remaining track + M3 stop dot at end
    ctx.lineCap = 'round';
    ctx.lineWidth = 4;
    ctx.strokeStyle = trackCol;
    const gap = activeW > 0 ? 8 : 0;
    if (pad + activeW + gap < w - pad) {
      ctx.beginPath();
      ctx.moveTo(pad + activeW + gap, midY);
      ctx.lineTo(w - pad, midY);
      ctx.stroke();
    }
    ctx.fillStyle = activeCol;
    ctx.beginPath();
    ctx.arc(w - pad, midY, 2.2, 0, Math.PI * 2);
    ctx.fill();

    // Active sinusoidal M3 Expressive wave
    if (activeW > 2) {
      const moving = state.running && state.phase !== 'idle' && state.phase !== 'done';
      const amp = moving ? 4.5 : 0;
      const wl = 28;
      ctx.strokeStyle = activeCol;
      ctx.lineWidth = 4.5;
      ctx.beginPath();
      for (let x = 0; x <= activeW; x += 2) {
        const y = midY + Math.sin((x / wl) * Math.PI * 2 - wavePhase) * amp;
        if (x === 0) ctx.moveTo(pad + x, y);
        else ctx.lineTo(pad + x, y);
      }
      ctx.stroke();
    }
    ctx.restore();
  }

  // ---------- SPARKLINE ----------
  function drawSparkline() {
    const dpr = window.devicePixelRatio || 1;
    const rect = sparkCanvas.getBoundingClientRect();
    if (!rect.width) return;
    if (sparkCanvas.width !== Math.round(rect.width * dpr)) {
      sparkCanvas.width = Math.round(rect.width * dpr);
      sparkCanvas.height = Math.round(76 * dpr);
    }
    const ctx = sparkCanvas.getContext('2d');
    ctx.save();
    ctx.scale(dpr, dpr);
    const w = rect.width, h = 76;
    ctx.clearRect(0, 0, w, h);

    const cs = getComputedStyle(document.documentElement);
    const col = state.phase === 'upload'
      ? cs.getPropertyValue('--md-tertiary').trim()
      : cs.getPropertyValue('--md-primary').trim();

    const pts = state.sparkPoints;
    if (pts.length < 2) {
      ctx.restore();
      return;
    }

    const maxV = Math.max(10, ...pts) * 1.12;
    const stepX = w / (pts.length - 1);

    ctx.beginPath();
    pts.forEach((v, i) => {
      const x = i * stepX;
      const y = h - 6 - (v / maxV) * (h - 14);
      if (i === 0) ctx.moveTo(x, y);
      else {
        const px = (i - 1) * stepX;
        const py = h - 6 - (pts[i - 1] / maxV) * (h - 14);
        const cx = (px + x) / 2;
        ctx.bezierCurveTo(cx, py, cx, y, x, y);
      }
    });

    ctx.lineWidth = 3;
    ctx.strokeStyle = col;
    ctx.lineJoin = 'round';
    ctx.lineCap = 'round';
    ctx.stroke();

    ctx.lineTo(w, h);
    ctx.lineTo(0, h);
    ctx.closePath();
    ctx.fillStyle = col;
    ctx.globalAlpha = 0.16;
    ctx.fill();
    ctx.restore();
  }

  function animLoop() {
    if (state.running) {
      wavePhase += 0.14;
      state.displayMbps += (state.liveMbps - state.displayMbps) * 0.22;
      if (state.phase === 'download' || state.phase === 'upload') {
        liveValue.textContent = formatSpeed(state.displayMbps);
        liveUnit.textContent = unitLabel();
        setGauge(state.displayMbps);
      }
    } else if (Math.abs(state.displayMbps - state.liveMbps) > 0.05) {
      state.displayMbps += (state.liveMbps - state.displayMbps) * 0.16;
      setGauge(state.displayMbps);
    }
    drawWavy();
    requestAnimationFrame(animLoop);
  }

  // ---------- AUTO BROWSER / OS DARK-LIGHT THEME ----------
  const colorSchemeMql = window.matchMedia ? window.matchMedia('(prefers-color-scheme: dark)') : null;
  function applySystemTheme() {
    const dark = colorSchemeMql ? colorSchemeMql.matches : true;
    document.documentElement.setAttribute('data-theme', dark ? 'dark' : 'light');
    drawSparkline();
    drawWavy();
  }
  if (colorSchemeMql) {
    if (colorSchemeMql.addEventListener) colorSchemeMql.addEventListener('change', applySystemTheme);
    else if (colorSchemeMql.addListener) colorSchemeMql.addListener(applySystemTheme);
  }

  const BASE_URL = (function () {
    try { return new URL('.', location.href).href; }
    catch { return ''; }
  })();

  function apiUrl(path) {
    return BASE_URL + path;
  }

  // ---------- SYNC CONFIG, PALETTE & CUSTOM BRANDING FROM SERVER ----------
  async function syncServerConfig() {
    try {
      const res = await fetch(apiUrl('api/config?r=' + Math.random()), { cache: 'no-store' });
      if (!res.ok) return;
      const cfg = await res.json();
      if (cfg.palette) document.documentElement.setAttribute('data-palette', cfg.palette);
      if (cfg.title) {
        const brandEl = document.querySelector('.brand-name');
        if (brandEl) brandEl.textContent = cfg.title;
        document.title = cfg.title;
      }
      if (cfg.badge) {
        $('hostChip').textContent = cfg.badge;
      } else if (cfg.hostname) {
        $('hostChip').textContent = `${cfg.platform} · ${cfg.hostname}`;
      }
      if (cfg.defaultUnit && !state.unitManual && cfg.defaultUnit !== state.unit) {
        state.unit = cfg.defaultUnit;
        document.querySelectorAll('.seg-item').forEach((b) => b.classList.toggle('active', b.dataset.unit === state.unit));
        if (state.phase !== 'ping') liveUnit.textContent = unitLabel();
        refreshMetrics();
      }
      if (cfg.streams) state.streams = cfg.streams;
      if (cfg.duration) state.duration = cfg.duration;
      if (cfg.dlChunkMb) state.dlChunkMb = cfg.dlChunkMb;
      configChip.textContent = `${state.streams} ${state.streams === 1 ? 'stream' : 'streams'} · ${state.duration}s`;
      drawSparkline();
    } catch {
      $('hostChip').textContent = location.host || 'Local';
    }
  }

  // ---------- UI HELPERS ----------
  function setPhase(phase, text) {
    state.phase = phase;
    heroCard.setAttribute('data-phase', phase);
    phaseLabel.textContent = text;
    $('cardPing').classList.toggle('active', phase === 'ping');
    $('cardJitter').classList.toggle('active', phase === 'ping');
    $('cardDownload').classList.toggle('active', phase === 'download');
    $('cardUpload').classList.toggle('active', phase === 'upload');
  }

  function refreshMetrics() {
    const r = state.results;
    $('valPing').textContent = r.ping != null ? r.ping.toFixed(1) : '—';
    $('valJitter').textContent = r.jitter != null ? r.jitter.toFixed(2) : '—';
    $('valDownload').textContent = formatSpeed(r.dlMbps);
    $('altDownload').textContent = r.dlMbps != null
      ? (state.unit === 'mbps' ? `${(r.dlMbps / 8).toFixed(1)} MB/s` : `${r.dlMbps.toFixed(1)} Mbps`)
      : '—';
    $('valUpload').textContent = formatSpeed(r.ulMbps);
    $('altUpload').textContent = r.ulMbps != null
      ? (state.unit === 'mbps' ? `${(r.ulMbps / 8).toFixed(1)} MB/s` : `${r.ulMbps.toFixed(1)} Mbps`)
      : '—';
    document.querySelectorAll('.unit-dyn').forEach((el) => (el.textContent = unitLabel()));
  }

  function sleep(ms) {
    return new Promise((r) => setTimeout(r, ms));
  }

  // ---------- SPEEDTEST PHASES (ALWAYS FULL: PING -> DOWNLOAD -> UPLOAD) ----------
  async function runPing(signal) {
    setPhase('ping', 'Ping');
    liveUnit.textContent = 'ms';
    state.sparkPoints = [];
    state.progress = 0;

    let warmOk = 0;
    for (let i = 0; i < 2; i++) {
      if (signal.aborted) return;
      try {
        const r = await fetch(apiUrl(`api/ping?w=${i}&r=${Math.random()}`), { cache: 'no-store', signal });
        if (r.ok) warmOk++;
      } catch (e) {
        if (signal.aborted) return;
      }
    }

    const samples = [];
    const count = 16;
    for (let i = 0; i < count; i++) {
      if (signal.aborted) return;
      try {
        const t0 = performance.now();
        const r = await fetch(apiUrl(`api/ping?i=${i}&r=${Math.random()}`), { cache: 'no-store', signal });
        if (!r.ok) continue;
        await r.text();
        const dt = performance.now() - t0;
        samples.push(dt);
        state.progress = (i + 1) / count;
        liveValue.textContent = dt.toFixed(1);
        state.results.ping = dt;
        if (samples.length > 1) {
          let sum = 0;
          for (let j = 1; j < samples.length; j++) sum += Math.abs(samples[j] - samples[j - 1]);
          state.results.jitter = sum / (samples.length - 1);
        }
        refreshMetrics();
      } catch (e) {
        if (signal.aborted) return;
      }
      await sleep(30);
    }

    if (signal.aborted || !samples.length) return;
    if (warmOk === 0 && samples.length === 0) throw new Error('Ping unreachable');
    const sorted = [...samples].sort((a, b) => a - b);
    const keep = Math.max(1, Math.floor(sorted.length * 0.8));
    state.results.ping = sorted.slice(0, keep).reduce((a, b) => a + b, 0) / keep;
    let sum = 0;
    for (let j = 1; j < samples.length; j++) sum += Math.abs(samples[j] - samples[j - 1]);
    state.results.jitter = samples.length > 1 ? sum / (samples.length - 1) : 0;
    liveValue.textContent = state.results.ping.toFixed(1);
    refreshMetrics();
  }

  // ---------- MULTI-CORE INLINE WEB WORKERS (eliminates single-thread JS/IPC bottleneck) ----------
  let dlWorkerUrl = null;
  let ulWorkerUrl = null;

  function getDlWorkerUrl() {
    if (dlWorkerUrl) return dlWorkerUrl;
    const code = `
      let stopped = false;
      let ctrl = null;
      self.onmessage = async (e) => {
        if (e.data === 'stop') {
          stopped = true;
          if (ctrl) try { ctrl.abort(); } catch {}
          return;
        }
        const { baseUrl, initialChunkBytes, maxChunkBytes, id } = e.data;
        ctrl = new AbortController();
        let curChunk = initialChunkBytes;
        let pending = 0;
        let lastPost = performance.now();
        let seq = 0;
        const flush = (force) => {
          const now = performance.now();
          if (pending > 0 && (force || now - lastPost >= 50)) {
            self.postMessage(pending);
            pending = 0;
            lastPost = now;
          }
        };
        while (!stopped) {
          const t0 = performance.now();
          let got = 0;
          try {
            const res = await fetch(baseUrl + 'api/download?size=' + curChunk + '&s=' + id + '&q=' + (seq++) + '&r=' + Math.random(), {
              cache: 'no-store',
              signal: ctrl.signal
            });
            if (!res.ok) throw new Error('HTTP ' + res.status);
            if (!res.body || !res.body.getReader) {
              const ab = await res.arrayBuffer();
              got += ab.byteLength;
              pending += ab.byteLength;
            } else {
              const reader = res.body.getReader();
              while (!stopped) {
                const { done, value } = await reader.read();
                if (done) break;
                if (value) {
                  got += value.byteLength;
                  pending += value.byteLength;
                  flush(false);
                }
              }
              try { await reader.cancel(); } catch {}
            }
            flush(true);
            const dt = performance.now() - t0;
            if (got >= curChunk && dt > 0 && dt < 280 && curChunk < maxChunkBytes) {
              curChunk = Math.min(maxChunkBytes, curChunk * 2);
            }
          } catch {
            flush(true);
            if (stopped) break;
            if (curChunk > 4 * 1024 * 1024) curChunk = Math.max(4 * 1024 * 1024, Math.floor(curChunk / 2));
            await new Promise((r) => setTimeout(r, 80));
          }
        }
        flush(true);
      };
    `;
    dlWorkerUrl = URL.createObjectURL(new Blob([code], { type: 'application/javascript' }));
    return dlWorkerUrl;
  }

  function getUlWorkerUrl() {
    if (ulWorkerUrl) return ulWorkerUrl;
    const code = `
      let stopped = false;
      let curXhr = null;
      const blobCache = {};
      function makeBlob(sizeBytes) {
        if (blobCache[sizeBytes]) return blobCache[sizeBytes];
        const baseSize = Math.min(sizeBytes, 4 * 1024 * 1024);
        const unit = new Uint8Array(baseSize);
        const seed = new Uint8Array(65536);
        if (self.crypto && crypto.getRandomValues) crypto.getRandomValues(seed);
        else for (let i = 0; i < seed.length; i++) seed[i] = (i * 131 + 17) & 255;
        for (let off = 0; off < unit.byteLength; off += 65536) {
          const len = Math.min(65536, unit.byteLength - off);
          unit.set(seed.subarray(0, len), off);
          unit[off] ^= (off >> 16) & 255;
        }
        const parts = [];
        let rem = sizeBytes;
        while (rem > 0) {
          if (rem >= unit.byteLength) { parts.push(unit); rem -= unit.byteLength; }
          else { parts.push(unit.subarray(0, rem)); rem = 0; }
        }
        const blob = new Blob(parts, { type: 'application/octet-stream' });
        blobCache[sizeBytes] = blob;
        return blob;
      }
      self.onmessage = (e) => {
        if (e.data === 'stop') {
          stopped = true;
          if (curXhr) try { curXhr.abort(); } catch {}
          return;
        }
        const { baseUrl } = e.data;
        const sizes = [256 * 1024, 512 * 1024, 1024 * 1024, 4 * 1024 * 1024, 16 * 1024 * 1024, 32 * 1024 * 1024];
        let sizeIdx = 2; // Start at 1 MB (safe for nginx/public proxies), auto-ramp up to 32 MB on fast LAN
        let maxSizeIdx = sizes.length - 1;
        let pending = 0;
        let lastPost = performance.now();
        const flush = (force) => {
          const now = performance.now();
          if (pending > 0 && (force || now - lastPost >= 50)) {
            self.postMessage(pending);
            pending = 0;
            lastPost = now;
          }
        };
        const fire = () => {
          if (stopped) { flush(true); return; }
          const payload = makeBlob(sizes[sizeIdx]);
          const t0 = performance.now();
          const xhr = new XMLHttpRequest();
          curXhr = xhr;
          let prev = 0;
          xhr.open('POST', baseUrl + 'api/upload?r=' + Math.random(), true);
          xhr.setRequestHeader('Content-Type', 'application/octet-stream');
          xhr.upload.onprogress = (ev) => {
            if (stopped) return;
            const d = ev.loaded - prev;
            if (d > 0) {
              prev = ev.loaded;
              pending += d;
              flush(false);
            }
          };
          xhr.onload = () => {
            if (xhr.status === 413) {
              // Proxy rejected body size -> cap max size and retry smaller
              if (sizeIdx > 0) { sizeIdx--; maxSizeIdx = sizeIdx; }
              pending = 0;
              if (!stopped) setTimeout(fire, 40);
              return;
            }
            if (xhr.status >= 200 && xhr.status < 300) {
              flush(true);
              const dt = performance.now() - t0;
              if (dt > 0 && dt < 220 && sizeIdx < maxSizeIdx) sizeIdx++;
            } else {
              pending = 0;
            }
            if (!stopped) fire();
          };
          xhr.onerror = () => {
            pending = 0;
            if (!stopped) setTimeout(fire, 80);
          };
          xhr.onabort = () => { flush(true); };
          try { xhr.send(payload); } catch { if (!stopped) setTimeout(fire, 80); }
        };
        fire();
      };
    `;
    ulWorkerUrl = URL.createObjectURL(new Blob([code], { type: 'application/javascript' }));
    return ulWorkerUrl;
  }

  function killWorkers() {
    state.activeWorkers.slice().forEach((w) => {
      try { w.postMessage('stop'); } catch {}
      try { w.terminate(); } catch {}
    });
    state.activeWorkers = [];
  }

  async function runDownload(signal) {
    setPhase('download', 'Download');
    liveUnit.textContent = unitLabel();
    state.sparkPoints = [];
    state.progress = 0;

    const durationMs = state.duration * 1000;
    const warmupMs = Math.min(1200, durationMs * 0.16);
    const initialChunkBytes = Math.min(state.dlChunkMb, 16) * 1024 * 1024;
    const maxChunkBytes = Math.max(state.dlChunkMb, 256) * 1024 * 1024;
    const tStart = performance.now();
    let totalBytes = 0;
    let steadyBytes = 0;
    let steadyStart = tStart;
    let steady = false;
    let ended = false;
    const win = [];

    const dlAbort = new AbortController();
    const onAbort = () => { dlAbort.abort(); killWorkers(); };
    signal.addEventListener('abort', onAbort);

    let usedWorkers = false;
    if (typeof Worker !== 'undefined') {
      try {
        const url = getDlWorkerUrl();
        for (let i = 0; i < state.streams; i++) {
          const w = new Worker(url);
          w.onmessage = (ev) => { if (!ended && typeof ev.data === 'number') totalBytes += ev.data; };
          w.postMessage({ baseUrl: BASE_URL, initialChunkBytes, maxChunkBytes, id: i });
          state.activeWorkers.push(w);
        }
        usedWorkers = true;
      } catch {
        killWorkers();
      }
    }

    const fallbackWorkers = [];
    if (!usedWorkers) {
      const worker = async (id) => {
        let seq = 0;
        let curChunk = initialChunkBytes;
        while (!ended && !dlAbort.signal.aborted) {
          const t0 = performance.now();
          let got = 0;
          try {
            const res = await fetch(apiUrl(`api/download?size=${curChunk}&s=${id}&q=${seq++}&r=${Math.random()}`), {
              cache: 'no-store',
              signal: dlAbort.signal
            });
            if (!res.ok) throw new Error('HTTP ' + res.status);
            if (!res.body || !res.body.getReader) {
              const ab = await res.arrayBuffer();
              got += ab.byteLength;
              totalBytes += ab.byteLength;
            } else {
              const reader = res.body.getReader();
              while (!ended && !dlAbort.signal.aborted) {
                const { done, value } = await reader.read();
                if (done) break;
                if (value) { got += value.byteLength; totalBytes += value.byteLength; }
              }
              try { await reader.cancel(); } catch {}
            }
            const dt = performance.now() - t0;
            if (got >= curChunk && dt > 0 && dt < 280 && curChunk < maxChunkBytes) {
              curChunk = Math.min(maxChunkBytes, curChunk * 2);
            }
          } catch {
            if (dlAbort.signal.aborted || ended) break;
            if (curChunk > 4 * 1024 * 1024) curChunk = Math.max(4 * 1024 * 1024, Math.floor(curChunk / 2));
            await sleep(80);
          }
        }
      };
      for (let i = 0; i < state.streams; i++) fallbackWorkers.push(worker(i));
    }

    await new Promise((resolve) => {
      const iv = setInterval(() => {
        const now = performance.now();
        const el = now - tStart;
        if (signal.aborted || el >= durationMs) {
          ended = true;
          dlAbort.abort();
          killWorkers();
          clearInterval(iv);
          resolve();
          return;
        }
        state.progress = Math.min(1, el / durationMs);
        if (!steady && el >= warmupMs) {
          steady = true;
          steadyBytes = totalBytes;
          steadyStart = now;
        }
        win.push({ t: now, b: totalBytes });
        while (win.length > 2 && now - win[0].t > 750) win.shift();
        if (win.length >= 2) {
          const dt = (win[win.length - 1].t - win[0].t) / 1000;
          const db = win[win.length - 1].b - win[0].b;
          if (dt > 0.05) {
            const mbps = (db * 8) / (dt * 1e6);
            state.liveMbps = mbps;
            if (steady) {
              state.sparkPoints.push(mbps);
              if (state.sparkPoints.length > 72) state.sparkPoints.shift();
              drawSparkline();
            }
          }
        }
        if (steady) {
          const sSec = (now - steadyStart) / 1000;
          if (sSec > 0.15) state.results.dlMbps = ((totalBytes - steadyBytes) * 8) / (sSec * 1e6);
        }
        refreshMetrics();
      }, 100);
    });

    signal.removeEventListener('abort', onAbort);
    if (fallbackWorkers.length) await Promise.allSettled(fallbackWorkers);

    if (!signal.aborted) {
      const sSec = (performance.now() - steadyStart) / 1000;
      const bytes = steady ? (totalBytes - steadyBytes) : totalBytes;
      if (sSec > 0.1) state.results.dlMbps = (bytes * 8) / (sSec * 1e6);
      state.liveMbps = state.results.dlMbps || 0;
      state.progress = 1;
      refreshMetrics();
    }
  }

  function getUploadBlobFallback(sizeBytes) {
    const unitSize = Math.min(sizeBytes, 1024 * 1024);
    const buf = new Uint8Array(unitSize);
    const seed = new Uint8Array(65536);
    if (window.crypto && crypto.getRandomValues) crypto.getRandomValues(seed);
    else for (let i = 0; i < seed.length; i++) seed[i] = (i * 131 + 17) & 255;
    for (let off = 0; off < buf.byteLength; off += 65536) {
      const len = Math.min(65536, buf.byteLength - off);
      buf.set(seed.subarray(0, len), off);
      buf[off] ^= (off >> 16) & 255;
    }
    const parts = [];
    let rem = sizeBytes;
    while (rem > 0) {
      if (rem >= buf.byteLength) { parts.push(buf); rem -= buf.byteLength; }
      else { parts.push(buf.subarray(0, rem)); rem = 0; }
    }
    return new Blob(parts, { type: 'application/octet-stream' });
  }

  async function runUpload(signal) {
    setPhase('upload', 'Upload');
    liveUnit.textContent = unitLabel();
    state.sparkPoints = [];
    state.progress = 0;
    state.liveMbps = 0;

    const durationMs = state.duration * 1000;
    const warmupMs = Math.min(1400, durationMs * 0.18);

    const tStart = performance.now();
    let totalBytes = 0;
    let steadyBytes = 0;
    let steadyStart = tStart;
    let steady = false;
    let ended = false;
    const win = [];
    state.activeXhrs = [];

    const count = Math.min(state.streams, 6);
    const onAbort = () => killWorkers();
    signal.addEventListener('abort', onAbort);

    let usedWorkers = false;
    if (typeof Worker !== 'undefined') {
      try {
        const url = getUlWorkerUrl();
        for (let i = 0; i < count; i++) {
          const w = new Worker(url);
          w.onmessage = (ev) => { if (!ended && typeof ev.data === 'number') totalBytes += ev.data; };
          w.postMessage({ baseUrl: BASE_URL });
          state.activeWorkers.push(w);
        }
        usedWorkers = true;
      } catch {
        killWorkers();
      }
    }

    if (!usedWorkers) {
      const sizes = [256 * 1024, 512 * 1024, 1024 * 1024, 4 * 1024 * 1024, 16 * 1024 * 1024];
      const spawn = () => {
        if (ended || signal.aborted) return;
        let sizeIdx = 2; // 1 MB start
        let maxIdx = sizes.length - 1;
        const sendOne = () => {
          if (ended || signal.aborted) return;
          const payload = getUploadBlobFallback(sizes[sizeIdx]);
          const t0 = performance.now();
          const xhr = new XMLHttpRequest();
          let prev = 0;
          state.activeXhrs.push(xhr);
          xhr.open('POST', apiUrl(`api/upload?r=${Math.random()}`), true);
          xhr.setRequestHeader('Content-Type', 'application/octet-stream');
          xhr.upload.onprogress = (e) => {
            if (ended || signal.aborted) return;
            const d = e.loaded - prev;
            if (d > 0) { totalBytes += d; prev = e.loaded; }
          };
          const remove = () => {
            const idx = state.activeXhrs.indexOf(xhr);
            if (idx >= 0) state.activeXhrs.splice(idx, 1);
          };
          xhr.onload = () => {
            remove();
            if (xhr.status === 413 && sizeIdx > 0) { sizeIdx--; maxIdx = sizeIdx; }
            else if (xhr.status >= 200 && xhr.status < 300) {
              const dt = performance.now() - t0;
              if (dt > 0 && dt < 220 && sizeIdx < maxIdx) sizeIdx++;
            }
            if (!ended && !signal.aborted) sendOne();
          };
          xhr.onerror = () => {
            remove();
            if (!ended && !signal.aborted) setTimeout(sendOne, 80);
          };
          xhr.onabort = remove;
          try { xhr.send(payload); } catch { remove(); if (!ended && !signal.aborted) setTimeout(sendOne, 80); }
        };
        sendOne();
      };
      for (let i = 0; i < count; i++) spawn();
    }

    await new Promise((resolve) => {
      const iv = setInterval(() => {
        const now = performance.now();
        const el = now - tStart;
        if (signal.aborted || el >= durationMs) {
          ended = true;
          clearInterval(iv);
          killWorkers();
          state.activeXhrs.slice().forEach((x) => { try { x.abort(); } catch {} });
          state.activeXhrs = [];
          resolve();
          return;
        }
        state.progress = Math.min(1, el / durationMs);
        if (!steady && el >= warmupMs) {
          steady = true;
          steadyBytes = totalBytes;
          steadyStart = now;
        }
        win.push({ t: now, b: totalBytes });
        while (win.length > 2 && now - win[0].t > 800) win.shift();
        if (win.length >= 2) {
          const dt = (win[win.length - 1].t - win[0].t) / 1000;
          const db = win[win.length - 1].b - win[0].b;
          if (dt > 0.05) {
            const mbps = (db * 8) / (dt * 1e6);
            state.liveMbps = mbps;
            if (steady) {
              state.sparkPoints.push(mbps);
              if (state.sparkPoints.length > 72) state.sparkPoints.shift();
              drawSparkline();
            }
          }
        }
        if (steady) {
          const sSec = (now - steadyStart) / 1000;
          if (sSec > 0.15) state.results.ulMbps = ((totalBytes - steadyBytes) * 8) / (sSec * 1e6);
        }
        refreshMetrics();
      }, 100);
    });

    signal.removeEventListener('abort', onAbort);

    if (!signal.aborted) {
      const sSec = (performance.now() - steadyStart) / 1000;
      const bytes = steady ? (totalBytes - steadyBytes) : totalBytes;
      if (sSec > 0.1) state.results.ulMbps = (bytes * 8) / (sSec * 1e6);
      state.liveMbps = state.results.ulMbps || 0;
      state.progress = 1;
      refreshMetrics();
    }
  }

  async function reportResultToServer() {
    try {
      const r = state.results;
      const body = `dl=${(r.dlMbps || 0).toFixed(2)}&ul=${(r.ulMbps || 0).toFixed(2)}&ping=${(r.ping || 0).toFixed(2)}&jitter=${(r.jitter || 0).toFixed(2)}`;
      await fetch(apiUrl('api/result'), {
        method: 'POST',
        headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
        body
      });
    } catch {}
  }

  async function startTest() {
    if (state.running) {
      stopTest();
      return;
    }

    await syncServerConfig();

    state.running = true;
    state.abortCtrl = new AbortController();
    const signal = state.abortCtrl.signal;

    state.results = { ping: null, jitter: null, dlMbps: null, ulMbps: null };
    state.liveMbps = 0;
    state.displayMbps = 0;
    state.sparkPoints = [];
    state.progress = 0;
    refreshMetrics();
    drawSparkline();

    startBtn.classList.add('running');
    ctaIcon.innerHTML = ICON_STOP;
    ctaLabel.textContent = 'Stop';

    try {
      await runPing(signal);
      if (!signal.aborted) await runDownload(signal);
      if (!signal.aborted) await runUpload(signal);

      if (!signal.aborted) {
        setPhase('done', 'Done');
        state.liveMbps = state.results.dlMbps || 0;
        liveValue.textContent = formatSpeed(state.liveMbps);
        liveUnit.textContent = unitLabel();
        await reportResultToServer();
      }
    } catch {
      if (!signal.aborted) setPhase('idle', 'Error');
    } finally {
      state.running = false;
      startBtn.classList.remove('running');
      ctaIcon.innerHTML = ICON_PLAY;
      ctaLabel.textContent = state.phase === 'done' ? 'Again' : 'Start';
    }
  }

  function stopTest() {
    if (state.abortCtrl) state.abortCtrl.abort();
    killWorkers();
    state.activeXhrs.slice().forEach((x) => { try { x.abort(); } catch {} });
    state.activeXhrs = [];
    state.running = false;
    setPhase('idle', 'Stopped');
    startBtn.classList.remove('running');
    ctaIcon.innerHTML = ICON_PLAY;
    ctaLabel.textContent = 'Start';
  }

  // Events
  startBtn.addEventListener('click', startTest);

  document.querySelectorAll('.seg-item').forEach((btn) => {
    btn.addEventListener('click', () => {
      state.unit = btn.dataset.unit;
      state.unitManual = true;
      localStorage.setItem('ms_unit', state.unit);
      document.querySelectorAll('.seg-item').forEach((b) => b.classList.toggle('active', b.dataset.unit === state.unit));
      refreshMetrics();
      if (state.phase !== 'ping') {
        liveUnit.textContent = unitLabel();
        if (!state.running && state.phase === 'done') {
          liveValue.textContent = formatSpeed(state.results.dlMbps || 0);
        }
      }
    });
  });

  window.addEventListener('resize', () => {
    drawWavy();
    drawSparkline();
  });

  // Poll server config every 2.5s so palette/branding/settings changes apply live!
  applySystemTheme();
  initGauge();
  document.querySelectorAll('.seg-item').forEach((b) => b.classList.toggle('active', b.dataset.unit === state.unit));
  liveUnit.textContent = unitLabel();
  refreshMetrics();
  syncServerConfig();
  setInterval(() => { if (!state.running) syncServerConfig(); }, 2500);
  requestAnimationFrame(animLoop);
})();
