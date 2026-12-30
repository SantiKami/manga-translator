// ทำงานใน isolated world: สคริปต์ของหน้าเว็บเรียก bridge นี้ไม่ได้
(() => {
  if (window.__mt) return;
  const MIN = Math.min(300, innerWidth * 0.6), items = new Map(), jobs = new Map();
  let failed = new WeakMap();
  let bridge, mode = 'off', visible = true, thai = true, seq = 0;
  let limit = { images: 2, texts: 3, ahead: 3 };  // งานพร้อมกัน และแปลภาพล่วงหน้ากี่จอ (มือถือตั้งน้อยกว่า)
  const wants = (what, m = mode) => m === what || m === 'both';
  const urlOf = i => i.currentSrc || i.src, srcOf = i => i.srcset || urlOf(i);  // srcset: ซูมแล้วเบราว์เซอร์เลือกไฟล์คนละขนาด แต่ยังเป็นภาพเดิม
  const lost = [], KEEP = 6;  // ภาพที่เพิ่งหายไปจากหน้า เผื่อเว็บสร้างภาพเดิมขึ้นใหม่
  let keys = new WeakMap();

  function eligible(img) {
    return img.isConnected && img.complete && img.naturalWidth >= MIN && img.naturalHeight >= MIN &&
      img.offsetWidth >= MIN && img.offsetHeight >= MIN;
  }
  function view() {  // ส่วนที่เห็นจริง ถ่างนิ้วซูมแล้วเหลือแค่บางส่วนของจอ
    const v = window.visualViewport, zoomed = v && v.scale > 1.02;
    return { top: zoomed ? v.offsetTop : 0, height: zoomed ? v.height : innerHeight };
  }
  function distance(img, v = view()) {  // 0 = อยู่ในจอ
    const r = img.getBoundingClientRect();
    return Math.max(0, r.top - v.top - v.height, (v.top - r.bottom) * 3);
  }
  function shown(img, v = view()) {  // ความสูงส่วนที่เห็นในจอ
    const r = img.getBoundingClientRect();
    return Math.min(r.bottom, v.top + v.height) - Math.max(r.top, v.top);
  }
  function place(it) {
    const { img, host, canvas } = it, cs = getComputedStyle(img), px = v => parseFloat(v) || 0;
    const l = px(cs.borderLeftWidth) + px(cs.paddingLeft), t = px(cs.borderTopWidth) + px(cs.paddingTop);
    const s = {
      left: img.offsetLeft + l + 'px', top: img.offsetTop + t + 'px',
      width: img.offsetWidth - l - px(cs.borderRightWidth) - px(cs.paddingRight) + 'px',
      height: img.offsetHeight - t - px(cs.borderBottomWidth) - px(cs.paddingBottom) + 'px',
      display: visible && img.offsetWidth ? 'block' : 'none', transform: cs.transform,
      zIndex: cs.zIndex === 'auto' ? '1' : cs.zIndex
    };
    for (const k in s) if (it.last[k] !== s[k]) host.style[k] = it.last[k] = s[k];
    if (canvas.style.objectFit !== cs.objectFit) canvas.style.objectFit = cs.objectFit;
    if (canvas.style.objectPosition !== cs.objectPosition) canvas.style.objectPosition = cs.objectPosition;
    if (img.nextSibling !== host && host.parentNode !== img.parentNode) img.after(host);
  }
  function drop(it) {
    it.host.remove(); jobs.delete(it.id); if (items.get(it.img) === it) items.delete(it.img);
    const i = lost.indexOf(it); if (i >= 0) lost.splice(i, 1);
  }
  function lose(it) { it.host.remove(); items.delete(it.img); lost.push(it); if (lost.length > KEEP) drop(lost[0]); }
  function read(img) {  // ภาพข้ามโดเมนอ่านไม่ได้ ได้ค่าว่าง
    let data = '';
    try {
      const c = document.createElement('canvas');
      c.width = img.naturalWidth; c.height = img.naturalHeight;
      c.getContext('2d').drawImage(img, 0, 0);
      data = c.toDataURL('image/jpeg', 0.95).split(',')[1] || '';
    } catch (e) { }
    let h = 0; for (let i = 0; i < data.length; i++) h = Math.imul(h, 31) + data.charCodeAt(i) | 0;
    keys.set(img, { src: srcOf(img), key: data && data.length + ':' + h });
    return data;
  }
  function keyOf(img) { const k = keys.get(img); if (k && k.src === srcOf(img)) return k.key; read(img); return keys.get(img).key; }
  // เว็บสร้างภาพเดิมใหม่ (เช่นตอนซูม): ย้ายคำแปลและงานที่ยังทำอยู่ไปที่ภาพใหม่ ไม่เริ่มแปลใหม่
  function adopt() {
    for (const img of document.images) {
      if (!lost.length) return;
      if (items.has(img) || !eligible(img)) continue;
      const it = lost.find(o => o.src === srcOf(img)) ||
        lost.find(o => o.key && o.w === img.naturalWidth && o.h === img.naturalHeight && o.key === keyOf(img));
      if (!it) continue;
      lost.splice(lost.indexOf(it), 1); it.img = img; it.src = srcOf(img); items.set(img, it); img.after(it.host); place(it);
    }
  }

  function start(img) {
    const host = document.createElement('div'), canvas = document.createElement('canvas');
    canvas.width = img.naturalWidth; canvas.height = img.naturalHeight;
    host.style.cssText = 'position:absolute;pointer-events:none;margin:0;padding:0;border:0;';
    canvas.style.cssText = 'width:100%;height:100%;display:block;';
    host.attachShadow({ mode: 'closed' }).append(canvas);
    const data = read(img);
    const it = { id: ++seq, img, src: srcOf(img), key: keys.get(img).key, w: img.naturalWidth, h: img.naturalHeight, host, canvas, ctx: canvas.getContext('2d'), last: {}, busy: true };
    items.set(img, it); jobs.set(it.id, it);
    img.after(host); place(it);
    bridge.translateImage(it.id, data, data ? '' : urlOf(img));  // อ่านไม่ได้ ให้โปรแกรมโหลดจาก URL เอง
  }
  function tick() {
    for (const it of [...items.values()]) {
      if (!it.img.isConnected || srcOf(it.img) !== it.src) lose(it); else place(it);
    }
    if (lost.length) adopt();
    if (!wants('images') || !visible) return;
    let busy = 0;
    for (const it of items.values()) busy += it.busy;
    if (busy >= limit.images) return;
    // แปลภาพที่เห็นมากที่สุดหรือใกล้จอที่สุดก่อน แล้วแปลล่วงหน้าต่อ
    const next = [...document.images].filter(i => !items.has(i) && failed.get(i) !== srcOf(i) && eligible(i))
      .map(i => [distance(i), i]).filter(x => x[0] < view().height * limit.ahead).sort((a, b) => a[0] - b[0] || shown(b[1]) - shown(a[1])).slice(0, limit.images - busy);
    next.forEach(x => start(x[1]));
  }

  // ---- ซ่อนกรอบโฆษณา ----
  const seen = new Set(), sheet = document.createElement('style');
  function hide(sel) {
    if (!sheet.isConnected) (document.head || document.documentElement).append(sheet);
    for (const s of sel) try { sheet.sheet.insertRule(s + '{display:none!important}'); } catch (e) { }
  }
  function sweep() {
    const cls = [], ids = [];
    for (const e of document.querySelectorAll('[class],[id]')) {
      for (const c of e.classList) if (!seen.has('.' + c)) { seen.add('.' + c); cls.push(c); }
      if (e.id && !seen.has('#' + e.id)) { seen.add('#' + e.id); ids.push(e.id); }
    }
    if (cls.length || ids.length) bridge.hideSelectors(location.href, cls, ids, r => hide(JSON.parse(r)));
  }

  // ---- โหมดแปลทั้งหน้า: แปลทีละย่อหน้าโดยคงลิงก์และรูปแบบไว้ ----
  const SKIP = 'script,style,noscript,template,textarea,input,select,pre,svg,math,canvas,video,audio,iframe,object,[translate="no"],.notranslate,[contenteditable=""],[contenteditable="true"]';
  const OPAQUE = 'code,kbd,samp,var';
  let units = [], owner = new WeakMap(), redos = new WeakMap(), batches = new Map(), dirty = true, lastScan = 0;
  const watcher = new MutationObserver(() => { dirty = true; });

  const isBlock = e => { const d = getComputedStyle(e).display; return d !== 'inline' && d !== 'contents' && !d.startsWith('ruby'); };
  function worth(s) {
    const letters = s.match(/\p{L}/gu) || [];
    return (letters.length > 1 || /[\u3040-\u30ff\u3400-\u9fff\uac00-\ud7af]/.test(s)) &&
      !(thai && (s.match(/[\u0e01-\u0e4e]/g) || []).length > s.length * 0.3);
  }
  // หน่วยแปล = ข้อความช่วงหนึ่งใน box โดยลูกแต่ละตัวที่เป็นลิงก์/ตัวหนาได้แท็ก <n> ของตัวเอง
  function addUnit(block, nodes) {
    while (nodes.length && !nodes[nodes.length - 1].data.trim()) nodes.pop();
    const real = nodes.filter(n => n.data.trim());
    if (!real.length || !worth(real.map(n => n.data).join(' '))) return;
    let box = real[0].parentElement;
    while (!real.every(n => box.contains(n))) box = box.parentElement;
    const u = { block, box, state: 'new', parts: nodes.map(n => ({ n, orig: n.data, out: n.data })), tags: [], raws: [], extra: [] };
    if (real.length === 1) {
      if (real[0].parentElement.closest(OPAQUE)) return;
      u.plain = u.parts.find(p => p.n === real[0]); u.src = real[0].data.replace(/\s+/g, ' ').trim();
    } else {
      let src = '';
      for (const p of u.parts) {
        if (p.n.parentNode === box) { u.raws.push(p); src += p.n.data; continue; }
        let top = p.n; while (top.parentNode && top.parentNode !== box) top = top.parentNode;
        if (!top.parentNode) { src += p.n.data; continue; }  // ช่องว่างนอก box
        const last = u.tags[u.tags.length - 1];
        if (last && last.top === top) last.parts.push(p); else u.tags.push({ top, parts: [p] });
        const t = u.tags[u.tags.length - 1], i = u.tags.length, open = `<${i}>`;
        src = t.parts.length > 1 ? src.slice(0, -(open.length + 1)) + p.n.data + `</${i}>` : src + open + p.n.data + `</${i}>`;
      }
      for (const t of u.tags) {
        const s = t.parts.map(p => p.n.data).join('');
        t.keep = !!t.top.matches(OPAQUE) || !/\p{L}{2}/u.test(s) && !worth(s) || t.top.tagName === 'SUP';
      }
      u.src = src.replace(/\s+/g, ' ').trim();
    }
    units.push(u); for (const p of u.parts) owner.set(p.n, u);
  }
  function scan() {
    dirty = false; lastScan = performance.now();
    const blocks = new Map();
    const block = e => { if (!blocks.has(e)) blocks.set(e, isBlock(e)); return blocks.get(e); };
    // ย่อหน้าที่หน้าเว็บเปลี่ยนข้อความเอง: ทิ้งแล้วแปลใหม่ (จำกัดครั้ง กันวนไม่รู้จบ)
    units = units.filter(u => {
      if (u.parts.every(p => p.n.isConnected && p.n.data === (visible ? p.out : p.orig))) return true;
      if (u.outSeq && visible) u.extra.forEach(n => n.remove());
      u.parts.forEach(p => owner.delete(p.n)); u.state = 'gone';
      redos.set(u.block, (redos.get(u.block) || 0) + 1); return false;
    });
    const w = document.createTreeWalker(document.body, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT, {
      acceptNode: n => n.nodeType === 1 && n.matches(SKIP) ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT });
    let cur = null, nodes = [];
    const flush = () => { if (nodes.length && !((redos.get(cur) || 0) > 5)) addUnit(cur, nodes); cur = null; nodes = []; };
    for (let n; (n = w.nextNode());) {
      if (n.nodeType === 1) { if (n.tagName === 'BR' || n.tagName === 'IMG' || block(n)) flush(); continue; }
      if (owner.has(n)) { flush(); continue; }
      let b = n.parentElement; while (b !== document.body && !block(b)) b = b.parentElement;
      if (cur && b !== cur) flush();
      if (!cur && !n.data.trim()) continue;
      cur = b; nodes.push(n);
    }
    flush();
  }
  function arrange(u, seq) {  // เรียงลูกของ box ตาม seq โดยไม่ยุ่งกับส่วนที่ไม่ใช่ของหน่วยนี้
    const mine = new Set([...u.raws.map(p => p.n), ...u.tags.map(t => t.top), ...u.extra]);
    let end = u.box.lastChild; while (end && !mine.has(end)) end = end.previousSibling;
    let ref = end ? end.nextSibling : null;
    for (let i = seq.length - 1; i >= 0; i--) { if (seq[i].nextSibling !== ref || seq[i].parentNode !== u.box) u.box.insertBefore(seq[i], ref); ref = seq[i]; }
  }
  function write(u, translated = visible) {
    if (u.outSeq) {
      if (translated) arrange(u, u.outSeq);
      else { arrange(u, u.origSeq); u.extra.forEach(n => n.remove()); }
    }
    for (const p of u.parts) { const v = translated ? p.out : p.orig; if (p.n.data !== v) p.n.data = v; }
    watcher.takeRecords();
  }
  function showText() { units.forEach(u => u.state === 'done' && write(u)); }
  function clearText() {
    units.forEach(u => u.state === 'done' && write(u, false));
    units = []; owner = new WeakMap(); redos = new WeakMap(); batches.clear(); dirty = true; watcher.disconnect();
  }
  function apply(u, text) {
    if (u.plain) {
      const o = u.plain.orig; u.plain.out = o.match(/^\s*/)[0] + text.replace(/<\/?\d+>/g, '') + o.match(/\s*$/)[0];
    } else {
      const used = new Set(), seq = [], strip = t => t.replace(/<\/?\d+>/g, '');
      const raw = t => { t = strip(t); if (t) { const n = document.createTextNode(t); u.extra.push(n); owner.set(n, u); seq.push(n); } };
      let at = 0;
      for (const m of text.matchAll(/<(\d+)>(.*?)<\/\1>/g)) {
        const t = u.tags[m[1] - 1]; if (!t || used.has(t)) continue;
        raw(text.slice(at, m.index)); at = m.index + m[0].length; used.add(t); seq.push(t.top);
        if (!t.keep) { const k = t.parts.findIndex(p => p.orig.trim()); t.parts.forEach((p, i) => { p.out = i === k ? strip(m[2]) : ''; }); }
      }
      raw(text.slice(at));
      for (const t of u.tags) if (!used.has(t)) { seq.push(t.top); if (!t.keep) t.parts.forEach(p => { p.out = ''; }); }
      u.raws.forEach(p => { p.out = ''; seq.push(p.n); });
      u.origSeq = [...new Set(u.parts.map(p => { let e = p.n; while (e && e.parentNode !== u.box) e = e.parentNode; return e; }).filter(Boolean))];
      u.outSeq = seq;
    }
    u.state = 'done'; write(u);
  }
  function gotText(id, i, text) { const u = (batches.get(id) || [])[i]; if (u && u.state === 'busy') apply(u, text); }
  function textDone(id, ok) {
    for (const u of batches.get(id) || []) if (u.state === 'busy') u.state = 'failed';
    batches.delete(id); textTick();
  }
  function textTick() {
    if (!wants('page') || !visible || !bridge || !document.body) return;
    if (dirty && performance.now() - lastScan > 600) {
      watcher.disconnect(); scan();
      watcher.observe(document.body, { childList: true, characterData: true, subtree: true });
    }
    const most = mode === 'both' ? Math.max(1, limit.texts - 1) : limit.texts;  // เหลือที่ให้ภาพด้วย
    if (batches.size >= most) return;
    const near = [];
    for (const u of units) if (u.state === 'new' && u.block.isConnected) {
      const r = u.block.getBoundingClientRect();
      if (r.width && r.height && r.bottom > -innerHeight / 2 && r.top < innerHeight * 2.5) {
        const main = u.block.closest('nav,header,footer,aside,[role=navigation]') ? 1 : 0;
        near.push([r.bottom < 0 ? innerHeight * 3 - r.bottom : r.top < innerHeight ? main * innerHeight + r.top / 1e4 : r.top + innerHeight, u]);
      }
    }
    near.sort((a, b) => a[0] - b[0]);
    while (near.length && batches.size < most) {
      const batch = []; let size = 0;
      while (near.length && batch.length < 10 && (!batch.length || size + near[0][1].src.length < 700)) { const u = near.shift()[1]; u.state = 'busy'; size += u.src.length; batch.push(u); }
      const id = ++seq; batches.set(id, batch); bridge.translateTexts(id, JSON.stringify(batch.map(u => u.src)));
    }
  }

  window.__mt = {
    setMode(v) {
      if (!wants('images', v)) [...items.values(), ...lost].forEach(drop);
      if (!wants('page', v)) clearText();
      mode = v; tick(); textTick();
    },
    ahead() { const b = [...items.values()].filter(it => it.busy); return b.length > 0 && b.every(it => distance(it.img) > 0); },  // กำลังแปลแต่ภาพที่ยังไม่เห็น
    setVisible(v) { visible = v; tick(); showText(); },
    redo() { [...items.values(), ...lost].forEach(drop); failed = new WeakMap(); clearText(); tick(); textTick(); }
  };
  new QWebChannel(qt.webChannelTransport, ch => {
    bridge = ch.objects.bridge;
    bridge.patch.connect(async (id, json) => {
      const it = jobs.get(id); if (!it) return;
      const p = JSON.parse(json), raw = atob(p.png), a = new Uint8Array(raw.length);
      for (let i = 0; i < raw.length; i++) a[i] = raw.charCodeAt(i);
      // ภาพที่โปรแกรมโหลดเองอาจขนาดต่างจากที่หน้าเว็บแสดง จึงปรับสเกลให้ตรง
      const k = p.iw ? it.canvas.width / p.iw : 1;
      it.ctx.drawImage(await createImageBitmap(new Blob([a], { type: 'image/png' })), p.x * k, p.y * k, p.w * k, p.h * k);
    });
    bridge.done.connect((id, ok) => {
      const it = jobs.get(id); if (!it) return;
      it.busy = false;
      if (!ok) { failed.set(it.img, it.src); drop(it); }
      tick();
    });
    bridge.state(s => { const o = JSON.parse(s); mode = o.mode; visible = o.visible; thai = o.thai; Object.assign(limit, o.limit); tick(); textTick(); });
    bridge.text.connect(gotText); bridge.textDone.connect(textDone);
    setInterval(textTick, 250); addEventListener('scroll', () => { textTick(); }, { passive: true, capture: true });
    bridge.hideSelectors(location.href, [], [], r => hide(JSON.parse(r)));
    sweep(); setInterval(sweep, 1500);
    setInterval(tick, 200);
    document.addEventListener('load', e => e.target.tagName === 'IMG' && tick(), true);
  });
})();
