/**
 * 自检用的中继客户端：把手机端要做的事（加密发、解密收）抽成一个函数。
 *
 * 线格式必须与两端一致：iv(12) ‖ tag(16) ‖ 密文，AAD = 频道名。
 */
import { createCipheriv, createDecipheriv, randomBytes } from 'node:crypto'
import dns from 'node:dns'
dns.setDefaultResultOrder('ipv4first')

export async function relayClient(pair, cmd, timeoutMs = 25_000) {
  const u = new URL(pair.replace('arsnova://pair', 'http://x'))
  const relay = (u.searchParams.get('relay') || 'https://ntfy.sh').replace(/\/+$/, '')
  const ch = u.searchParams.get('ch')
  const KEY = Buffer.from(u.searchParams.get('key') || '', 'base64')
  if (!ch || KEY.length !== 32) throw new Error('配对串无效（ch 或 key 不对）')

  const UP = `arsnova-${ch}-up`
  const DOWN = `arsnova-${ch}-down`

  const seal = (o) => {
    const iv = randomBytes(12)
    const c = createCipheriv('aes-256-gcm', KEY, iv)
    c.setAAD(Buffer.from(ch))
    const ct = Buffer.concat([c.update(JSON.stringify(o), 'utf8'), c.final()])
    return Buffer.concat([iv, c.getAuthTag(), ct]).toString('base64')
  }
  const open = (b64) => {
    const raw = Buffer.from(b64, 'base64')
    const d = createDecipheriv('aes-256-gcm', KEY, raw.subarray(0, 12))
    d.setAAD(Buffer.from(ch))
    d.setAuthTag(raw.subarray(12, 28))
    return JSON.parse(Buffer.concat([d.update(raw.subarray(28)), d.final()]).toString('utf8'))
  }

  const id = randomBytes(8).toString('hex')
  const since = Math.floor(Date.now() / 1000)
  const body = seal({ ...cmd, id })
  const post = await fetch(`${relay}/${UP}`, { method: 'POST', body })
  if (!post.ok) throw new Error('发不出去：HTTP ' + post.status)

  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    const r = await fetch(`${relay}/${DOWN}/json?poll=1&since=${since}`)
    const text = await r.text()
    for (const line of text.split('\n')) {
      if (!line.trim()) continue
      let m
      try { m = JSON.parse(line) } catch { continue }
      if (m.event !== 'message' || !m.message) continue
      let res
      try { res = open(m.message) } catch { continue }
      if (res.id === id) return res
    }
    await new Promise((r) => setTimeout(r, 1000))
  }
  return null
}
