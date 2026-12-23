// Liga o cálculo da Central (variável CORE, que vem no arquivo importado) aos dados do aparelho.
// D = documentos guardados; IB = busca nova já decifrada, ou null. Devolve só o que mudou e o resumo para a tela.
function rodar(hoje, agora, avisar) {
  const mudou = {};
  const guarda = (w) => { for (const k of Object.keys(w)) { D[k] = w[k]; mudou[k] = w[k]; } };
  const c0 = D.contas || {};
  if (IB && Date.parse(IB.at) > (Date.parse(c0.atualizadoEm) || 0)) guarda(CORE.montarEscritas(D, IB, new Date(Date.parse(IB.at)).toISOString(), hoje, 'inbox').writes);
  const m = hoje.slice(0, 7), memo = {};
  const resumo = (x) => memo[x] || (memo[x] = CORE.resumoMes(D, x));
  const r = resumo(m), lim = CORE.limiteDoMes(D, m, resumo).valor;
  const dias = new Date(Date.UTC(+m.slice(0, 4), +m.slice(5, 7), 0)).getUTCDate(), resta = dias - +hoje.slice(8, 10) + 1;
  const mes = CORE.MESL[+m.slice(5, 7) - 1];
  const mil = (s) => s.replace(/\B(?=(\d{3})+(?!\d))/g, '.');
  const R = (v) => (v < -0.5 ? '−' : '') + 'R$ ' + mil(String(Math.round(Math.abs(v))));
  const R2 = (v) => { const p = Math.abs(v).toFixed(2).split('.'); return 'R$ ' + mil(p[0]) + ',' + p[1]; };
  const c = D.contas || {}, dadosDe = c.atualizadoEm || null;

  // Avisos: cada faixa, parcelamento e banco parado avisa uma vez só.
  const avisos = [];
  if (avisar) {
    const a = D.alertas || {}, st = a.mes === m ? a : { nivel: 0, novas: [], pix: [] };
    const pct = lim > 0 ? r.gasto / lim * 100 : r.gasto > 0 ? 999 : 0, nivel = [70, 80, 90, 95, 100].filter((n) => pct >= n).pop() || 0;
    const novas = r.novas.filter((t) => !(st.novas || []).includes(t.id)), pix = r.pixCred.filter((t) => !(st.pix || []).includes(t.id));
    if (nivel > (st.nivel || 0)) {
      if (lim <= 0) avisos.push(['limite', 'Limite de ' + mes + ' zerado', 'O mês passado estourou e já tem ' + R(r.gasto) + ' de gasto neste.']);
      else if (nivel >= 100) avisos.push(['limite', 'Passou do limite de ' + mes, R(r.gasto) + ' de ' + R(lim) + ': ' + R(r.gasto - lim) + ' acima.']);
      else avisos.push(['limite', nivel + '% do limite de ' + mes, 'Foram ' + R(r.gasto) + ' de ' + R(lim) + '. Sobram ' + R(lim - r.gasto) + ' para ' + resta + (resta === 1 ? ' dia.' : ' dias.')]);
    }
    if (novas.length) avisos.push(['parcela', 'Parcelamento novo', novas.map((t) => t.m + ' em ' + t.pt + '× de ' + R2(t.valor)).join('; ') + '.']);
    if (pix.length) avisos.push(['pix', 'Pix no crédito', pix.map((t) => t.m + ' ' + R2(t.valor)).join('; ') + '. Tem juros.']);
    const parados = BANCOS.filter((b) => (b.status && b.status !== 'UPDATED' && b.status !== 'UPDATING') || (b.atualizado && Date.parse(agora) - Date.parse(b.atualizado) > 3 * 864e5)).map((b) => b.banco);
    let paradoEm = a.paradoEm || null;
    const velho = dadosDe && Date.parse(agora) - Date.parse(dadosDe) > 48 * 36e5;
    if ((parados.length || velho) && !(paradoEm && Date.parse(agora) - Date.parse(paradoEm) < 3 * 864e5)) {
      avisos.push(['parado', 'Gastos desatualizados', parados.length ? parados.join(', ') + ': sem atualizar há mais de 3 dias ou pedindo nova conexão no Meu Pluggy.' : 'A busca automática não traz nada novo há mais de 2 dias.']);
      paradoEm = agora;
    }
    guarda({ alertas: { ...a, mes: m, nivel: Math.max(nivel, st.nivel || 0), novas: [...(st.novas || []), ...novas.map((t) => t.id)], pix: [...(st.pix || []), ...pix.map((t) => t.id)], paradoEm } });
  }
  const ultimas = r.tx.filter((t) => t.k === 'var' && !t.prevista && t.d <= hoje).slice(0, 5).map((t) => ({ d: t.d.slice(8, 10) + '/' + t.d.slice(5, 7), nome: t.m, valor: R2(t.valor) }));
  const livre = lim - r.gasto;
  return JSON.stringify({ mudou, avisos: avisos.map(([id, titulo, texto]) => ({ id, titulo, texto })), resumo: {
    mes, livre: R(livre), estourou: livre < 0, gasto: R(r.gasto), limite: R(lim), parte: lim > 0 ? Math.min(1, r.gasto / lim) : 1,
    porDia: livre > 0 ? R(Math.floor(livre / resta)) : '', dadosDe, ultimas } });
}
