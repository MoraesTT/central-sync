// Dá à página, dentro do app, o mesmo window.claude que ela usa no Claude. Banco e agenda vêm do celular; o que não existe aqui responde "não ligado".
(() => {
  'use strict';
  const N = window.CentralNativo; if (!N) return;
  const pede = (s) => { const r = JSON.parse(s); if (r.erro) throw { code: r.erro === 'SecurityException' ? 'server_not_connected' : 'tool_error' }; return r.ok; };
  const copia = (x) => JSON.parse(JSON.stringify(x));

  // ---- banco: tudo numa pasta só; o que está em lists/<nome> leva o nome na frente do id ----
  const docs = JSON.parse(N.docs()); const ouvintes = new Set();
  // Conta nova que o próprio celular baixou vale mais que a cópia que veio no app.
  const doBanco = () => { let b = null; try { b = pede(N.banco()); } catch (_) { /* não ligado */ } if (!b || !b.contas || String(b.contas.atualizadoEm) <= String((docs.contas || {}).atualizadoEm || '')) return false; Object.assign(docs, b); return true; };
  doBanco();
  const colecao = (caminho) => {
    const nome = (/\/lists\/(\w+)$/.exec(caminho || '') || [])[1]; const p = nome ? `l-${nome}--` : '';
    const meus = () => Object.keys(docs).filter((k) => (p ? k.startsWith(p) : !k.startsWith('l-')));
    const um = (k) => ({ id: k.slice(p.length), exists: k in docs, data: () => (k in docs ? copia(docs[k]) : undefined), metadata: { fromCache: false } });
    const foto = (tipo, ks) => ({ docs: meus().map(um), metadata: { fromCache: false }, docChanges: () => ks.map((k) => ({ type: tipo, doc: um(k) })) });
    const avisa = (tipo, k) => { for (const o of [...ouvintes]) if (o.p === p) o.f(foto(tipo, [k])); };
    // Foto pesa: fica no arquivo e só vem quando a página pede.
    if (nome === 'fotos') return { doc: (id) => { const k = p + id; return { get: async () => { const v = pede(N.le(k)); return { id, exists: !!v, data: () => v || undefined }; }, set: async (d) => { pede(N.grava(k, JSON.stringify(d))); }, delete: async () => { pede(N.apaga(k)); } }; } };
    return {
      doc: (id) => { const k = p + id; return {
        get: async () => um(k),
        set: async (d) => { pede(N.grava(k, JSON.stringify(d))); const novo = !(k in docs); docs[k] = copia(d); avisa(novo ? 'added' : 'modified', k); },
        delete: async () => { pede(N.apaga(k)); if (k in docs) { delete docs[k]; avisa('removed', k); } },
      }; },
      get: async () => foto('added', meus()),
      onSnapshot: (f) => { const o = { p, f, tudo: () => f(foto('added', meus())) }; ouvintes.add(o); setTimeout(o.tudo, 0); return () => ouvintes.delete(o); },
    };
  };
  const db = { collection: colecao };
  // O celular avisa quando baixou conta nova, e se ligar o banco deu certo.
  window.centralBanco = (ok, texto) => { if (doBanco()) for (const o of [...ouvintes]) if (!o.p) o.tudo(); if (texto) dispatchEvent(new CustomEvent('central-banco', { detail: { ok, texto } })); };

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
    update_event: (a) => { const { eventId, ...o } = a; if (o.useDefaultReminders === false && !o.overrideReminders) o.overrideReminders = []; pede(N.agendaMuda(eventId, JSON.stringify(o))); return {}; },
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
  try { Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText: async (t) => N.copia(String(t)) } }); } catch (_) { /* idem */ }

  // ---- quanto deixar livre no alto (relógio) e embaixo (barra do sistema) ----
  window.centralMargens = (t, b) => { const e = document.documentElement.style; e.setProperty('--topo', t + 'px'); e.setProperty('--base', b + 'px'); };
  const m = JSON.parse(N.margens()); window.centralMargens(m.t, m.b);
})();
