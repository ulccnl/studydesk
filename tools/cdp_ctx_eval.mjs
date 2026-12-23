// 用法: node cdp_ctx_eval.mjs <contextId|origin-substr> "<js>" [waitMs]
const list = await (await fetch('http://127.0.0.1:9222/json')).json();
const page = list.find((t) => t.type === 'page');
const ws = new WebSocket(page.webSocketDebuggerUrl);
let id = 0; const pending = new Map(); const ctxs = [];
ws.onmessage = (ev) => {
  const m = JSON.parse(ev.data);
  if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); }
  if (m.method === 'Runtime.executionContextCreated') ctxs.push(m.params.context);
};
await new Promise((res) => (ws.onopen = res));
const send = (method, params = {}) => new Promise((res) => { const i = ++id; pending.set(i, res); ws.send(JSON.stringify({ id: i, method, params })); });
await send('Runtime.enable');
await new Promise((r) => setTimeout(r, 800));
const key = process.argv[2];
const c = ctxs.find((x) => String(x.id) === key) || ctxs.find((x) => (x.origin || '').includes(key));
if (!c) { console.log('contexts:', ctxs.map((x) => `${x.id} ${x.origin}`).join(', ')); process.exit(1); }
const r = await send('Runtime.evaluate', { expression: process.argv[3], returnByValue: true, awaitPromise: true, contextId: c.id });
console.log(JSON.stringify(r.result?.result?.value ?? r.result ?? r, null, 1));
ws.close();
