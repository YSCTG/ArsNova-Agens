import io
p = r"arsnova-node.mjs"
s = io.open(p, encoding="utf-8").read()
a = '''async function publish(topic, payload) {
  const r = await fetch(`${RELAY}/${topic}`, {
    method: 'POST',
    headers: { 'Content-Type': 'text/plain' },
    body: payload,
  })
  if (!r.ok) throw new Error(`publish ${r.status}`)
}'''
b = '''/** 发一条消息。网络抖动很常见，失败重试三次再放弃。 */
async function publish(topic, payload) {
  let lastErr
  for (let i = 0; i < 3; i++) {
    try {
      const r = await fetch(`${RELAY}/${topic}`, {
        method: 'POST',
        headers: { 'Content-Type': 'text/plain' },
        body: payload,
      })
      if (r.ok) return
      lastErr = new Error(`publish ${r.status}`)
      if (r.status === 429) await sleep(3000 * (i + 1))
      else if (r.status < 500) throw lastErr          // 4xx 重试也没用
    } catch (e) {
      lastErr = e
    }
    await sleep(500 * (i + 1))
  }
  throw lastErr || new Error('publish failed')
}'''
assert a in s, "publish 锚点"
s = s.replace(a, b, 1)
io.open(p, "w", encoding="utf-8", newline="\n").write(s)
print("publish 加了重试")
