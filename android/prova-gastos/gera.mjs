// Gera, para o teste, um arquivo de ligação e uma busca cifrada com chaves e gastos inventados.
// uso: node gera.mjs <pasta> [AAAA-MM-DD] [compra a mais]. Se a pasta já tem chave, só refaz a busca, três horas mais nova.
import fs from 'node:fs'; import crypto from 'node:crypto';
const [dir, hoje = new Date().toISOString().slice(0, 10), mais] = process.argv.slice(2); fs.mkdirSync(dir, { recursive: true });
const nova = !mais;
const privateKey = nova ? crypto.generateKeyPairSync('rsa', { modulusLength: 2048 }).privateKey.export({ type: 'pkcs8', format: 'pem' }) : fs.readFileSync(dir + '/chave.txt', 'utf8');
const publicKey = crypto.createPublicKey(privateKey);
const gcm = (k, txt) => { const iv = crypto.randomBytes(12), c = crypto.createCipheriv('aes-256-gcm', k, iv); return { iv, data: Buffer.concat([c.update(txt, 'utf8'), c.final()]), tag: c.getAuthTag() }; };
const b = (x) => x.toString('base64'), m = hoje.slice(0, 7);
// CORE de mentira, com as mesmas funções que o app usa do verdadeiro
const core = `const CORE={MESL:['janeiro','fevereiro','março','abril','maio','junho','julho','agosto','setembro','outubro','novembro','dezembro'],
resumoMes:(D,m)=>{const tx=((D['tx_'+m]||{}).itens||[]).map(t=>({...t,k:'var',m:t.desc,valor:-t.v}));return{tx,gasto:tx.reduce((s,t)=>s+t.valor,0),novas:tx.filter(t=>t.pt>1),pixCred:[]};},
limiteDoMes:(D)=>({valor:D.config.limite}),
montarEscritas:(D,s,a)=>({writes:{['tx_'+s.tx[0].date.slice(0,7)]:{itens:s.tx.map(t=>({id:t.id,d:t.date,desc:t.description,v:t.amount,pt:t.pt}))},contas:{atualizadoEm:a}}})};`;
const codigo = 'ABCD-EFGH-JKMN-PQRS', sal = crypto.randomBytes(16), voltas = 200000;
const p = gcm(crypto.pbkdf2Sync(codigo.replace(/-/g, ''), sal, voltas, 32, 'sha256'), JSON.stringify({ pem: privateKey, core, docs: { config: { limite: 1000 }, ['tx_' + m]: { itens: [{ id: 'a', d: m + '-01', desc: 'Padaria Antiga', v: -100 }] }, contas: { atualizadoEm: '2020-01-01T00:00:00.000Z' } } }));
if (nova) fs.writeFileSync(dir + '/central-celular.json', JSON.stringify({ tipo: 'central-celular', v: 1, sal: b(sal), voltas, iv: b(p.iv), dados: b(Buffer.concat([p.data, p.tag])) }));
const at = new Date(Date.parse(hoje + (nova ? 'T06:00:00Z' : 'T09:00:00Z'))).toISOString().slice(0, 19) + '+00:00';
const k = crypto.randomBytes(32), e = gcm(k, JSON.stringify({ at, tx: [{ id: 'b', date: m + '-01', description: 'Mercado Açaí', amount: -850.5 }, { id: 'c', date: m + '-01', description: 'Loja', amount: -30, pt: 3 }, ...(mais ? [{ id: 'd', date: hoje, description: 'Compra Nova', amount: -mais }] : [])] }));
const kw = crypto.publicEncrypt({ key: publicKey, padding: crypto.constants.RSA_PKCS1_OAEP_PADDING, oaepHash: 'sha256' }, k);
fs.writeFileSync(dir + '/inbox.enc.json', JSON.stringify({ v: 1, at, n: 2, st: [{ banco: 'Banco A', status: 'UPDATED', atualizado: at }], k: b(kw), iv: b(e.iv), tag: b(e.tag), data: b(e.data) }));
if (nova) fs.writeFileSync(dir + '/chave.txt', privateKey);
