import io
p = r"arsnova-node.mjs"
s = io.open(p, encoding="utf-8").read()

start = s.find("/** 长轮询订阅：一次拿一批，处理完再来。断线自动重连。 */")
end = s.find("const sleep = (ms)")
assert start > 0 and end > start
new = '''/**
 * 订阅：一条长连接（SSE/ndjson），断了才重连。
 *
 * 之前用 poll=1 每 400ms 拉一次，直接被中继限流（429）。
 * 长连接只占一条，且消息是推过来的，延迟更低。
 */
async function subscribe(topic, onMessage) {
  let since = Math.floor(Date.now() / 1000) - 2
  const seen = new Set()
  let backoff = 2000

  for (;;) {
    try {
      const r = await fetch(`${RELAY}/${topic}/json?since=${since}`, {
        headers: { 'Accept': 'application/x-ndjson' },
        signal: AbortSignal.timeout(3600_000),
      })
      if (r.status === 429) {
        log(`中继限流，退避 ${Math.round(backoff / 1000)}s`)
        await sleep(backoff)
        backoff = Math.min(backoff * 2, 60_000)
        continue
      }
      if (!r.ok) throw new Error(`subscribe ${r.status}`)
      backoff = 2000
      const decoder = new TextDecoder()
      let buf = ''
      for await (const chunk of r.body) {
        buf += decoder.decode(chunk, { stream: true })
        let nl
        while ((nl = buf.indexOf('\\n')) >= 0) {
          const line = buf.slice(0, nl).trim()
          buf = buf.slice(nl + 1)
          if (!line) continue
          let msg
          try { msg = JSON.parse(line) } catch { continue }
          if (msg.event !== 'message' || !msg.message) continue
          // 重连时可能重放：同一个 id 只处理一次
          if (msg.id && seen.has(msg.id)) continue
          if (msg.id) {
            seen.add(msg.id)
            if (seen.size > 1000) seen.clear()
          }
          if (typeof msg.time === 'number') since = Math.max(since, msg.time + 1)
          try { await onMessage(msg.message) } catch (e) { log('处理消息出错: ' + e.message) }
        }
      }
      log('长连接结束，重连')
    } catch (e) {
      log('中继断线，' + Math.round(backoff / 1000) + 's 后重试：' + e.message)
      await sleep(backoff)
      backoff = Math.min(backoff * 2, 60_000)
    }
  }
}

'''
s = s[:start] + new + s[end:]
io.open(p, "w", encoding="utf-8", newline="\n").write(s)
print("改成 SSE 长连接")
