// ห่อ app/inject.js ตัวเดียวกับบนคอม: งานที่หน้าเว็บขอจะเข้าคิวไว้ แล้วแอพมาถามเอง จึงไม่ต้องเปิดช่องให้หน้าเว็บเรียกแอพ
(() => {
  if (window.__mt) return;
  const token = Math.random().toString(36).slice(2), out = [], calls = new Map();
  let n = 0;
  const signal = () => { const f = []; return { connect: g => f.push(g), emit: (...a) => f.forEach(g => g(...a)) }; };
  const bridge = {
    patch: signal(), done: signal(), text: signal(), textDone: signal(),
    state: f => f(/*STATE*/),
    hideSelectors(url, classes, ids, f) { calls.set(++n, f); out.push(['hideSelectors', n, url, classes, ids]); },
    translateImage(...a) { out.push(['translateImage', ...a]); },
    translateTexts(...a) { out.push(['translateTexts', ...a]); }
  };
  const qt = { webChannelTransport: 0 }, QWebChannel = function (_, ready) { ready({ objects: { bridge } }); };

  /*INJECT*/

  Object.assign(window.__mt, {
    poll: () => ({ token, ahead: __mt.ahead(), width: document.documentElement.clientWidth, q: out.splice(0) }),
    emit(t, name, ...a) { if (t === token) bridge[name].emit(...a); },  // ผลของหน้าเก่าต้องไม่ลงหน้าใหม่
    reply(t, id, v) { const f = calls.get(id); if (t === token && f) { calls.delete(id); f(v); } }
  });
  // เว็บที่ห้ามซูมทำให้ปุ่ม + และการถ่างนิ้วไม่ทำงาน
  const free = () => {
    const m = document.querySelector('meta[name=viewport]'); if (!m) return;
    const c = m.content.split(/[,;]/).filter(s => !/user-scalable|(max|min)imum-scale/i.test(s)).join(',');
    if (c !== m.content) m.content = c;
  };
  free(); setInterval(free, 1500);
})();
