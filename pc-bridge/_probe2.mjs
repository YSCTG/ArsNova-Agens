import dns from 'node:dns';
dns.setDefaultResultOrder('ipv4first');
try {
  const r = await fetch('https://ntfy.sh/v1/health', { signal: AbortSignal.timeout(5000) });
  console.log('ipv4first health:', r.status, await r.text());
} catch (e) { console.log('仍失败:', e.message); }
const rec = await dns.promises.lookup('ntfy.sh', { all: true });
console.log('解析结果:', JSON.stringify(rec));
