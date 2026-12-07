const url = 'https://ntfy.sh/arsnova-probe-test/json?since=1';
try {
  const r = await fetch(url, { headers: { Accept: 'application/x-ndjson' }, signal: AbortSignal.timeout(4000) });
  console.log('基本 fetch:', r.status, r.headers.get('content-type'));
} catch (e) { console.log('基本 fetch 失败:', e.message, e.cause && e.cause.message); }
try {
  const r2 = await fetch(url, { signal: AbortSignal.timeout(4000) });
  console.log('带 signal 无 Accept:', r2.status);
} catch (e) { console.log('第二种失败:', e.message, e.cause && e.cause.message); }
try {
  const r3 = await fetch('https://ntfy.sh/v1/health', { signal: AbortSignal.timeout(4000) });
  console.log('health:', r3.status, await r3.text());
} catch (e) { console.log('health 失败:', e.message, e.cause && e.cause.message); }
