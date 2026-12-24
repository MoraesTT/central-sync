// Dá à página, dentro do app, o mesmo window.claude que ela usa no Claude. Banco e agenda vêm do celular; o que não existe aqui responde "não ligado".
(() => {
  'use strict';
  const N = window.CentralNativo; if (!N) return;
  const pede = (s) => { const r = JSON.parse(s); if (r.erro) throw { code: r.erro === 'SecurityException' ? 'server_not_connected' : 'tool_error' }; return r.ok; };
  const copia = (x) => JSON.parse(JSON.stringify(x));

  // ---- banco ----
  const docs = JSON.parse(N.docs()); const ouvintes = new Set();
  const avisa = (tipo, ids, so) => { const foto = { docChanges: () => ids.map((id) => ({ type: tipo, doc: { id, data: () => copia(docs[id]) } })) }; for (const f of so ? [so] : ouvintes) f(foto); };
  const doc = (id) => ({
    get: async () => ({ exists: id in docs, data: () => (id in docs ? copia(docs[id]) : undefined) }),
    set: async (d) => { pede(N.grava(id, JSON.stringify(d))); const novo = !(id in docs); docs[id] = copia(d); avisa(novo ? 'added' : 'modified', [id]); },
    delete: async () => { pede(N.apaga(id)); if (id in docs) { avisa('removed', [id]); delete docs[id]; } },
  });
  const db = { collection: () => ({ doc, onSnapshot: (f) => { ouvintes.add(f); setTimeout(() => avisa('added', Object.keys(docs), f), 0); return () => ouvintes.delete(f); } }) };

  // ---- agenda do celular, com as respostas no formato do Google ----
  const FERIADOS = 'celular#holiday@celular'; const feriado = (e) => /#holiday@/.test(e.cal || '');
  const eventos = (a) => {
    if (!JSON.parse(N.estado()).agenda) throw { code: 'server_not_connected' };
    const visto = new Set();
    return pede(N.agenda(a.startTime.slice(0, 10), a.endTime.slice(0, 10))).filter((e) => feriado(e) === (a.calendarId === FERIADOS))
      // O mesmo convite em duas contas aparece uma vez.
      .filter((e) => { const k = e.summary + '|' + JSON.stringify(e.start); return !visto.has(k) && visto.add(k); });
  };
  const agenda = {
    list_calendars: () => ({ calendars: [{ id: FERIADOS, summary: 'Feriados' }] }),
    list_events: (a) => ({ summary: 'celular', events: eventos(a) }),
    create_event: (a) => ({ id: pede(N.agendaCria(JSON.stringify(a))) }),
    update_event: (a) => { pede(N.agendaAvisos(a.eventId, JSON.stringify(a.overrideReminders || []))); return {}; },
    delete_event: (a) => { pede(N.agendaApaga(a.eventId)); return {}; },
  };
  const mcp = {
    listTools: async () => ({ servers: [] }),
    callTool: async (servidor, nome, a) => { if (servidor !== 'Google Calendar' || !agenda[nome]) throw { code: 'server_not_connected' }; return { payload: agenda[nome](a || {}) }; },
  };

  const downloads = { save: async ({ filename, data }) => {
    const b = new Uint8Array(await data.arrayBuffer()); let s = ''; for (let i = 0; i < b.length; i += 8192) s += String.fromCharCode(...b.subarray(i, i + 8192));
    pede(N.salva(filename, data.type || 'application/octet-stream', btoa(s)));
  } };

  const tem = { db, mcp, downloads, user: { id: async () => 'celular' } };
  window.claude = { use: async (nome) => tem[nome] || null };
  try { Object.defineProperty(navigator, 'wakeLock', { configurable: true, value: { request: async () => { N.tela(true); return { release: async () => N.tela(false) }; } } }); } catch (_) { /* o navegador já tem o dele */ }
})();
