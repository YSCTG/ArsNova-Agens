#!/usr/bin/env node
/**
 * 手机端模拟器（只用来在没有手机的情况下验通整条链路）。
 * 用法：node _test-client.mjs "<配对串>" [agent|sh|ping]
 */
import { createCipheriv, createDecipheriv, randomBytes } from 'node:crypto'
import dns from 'node:dns'
dns.setDefaultResultOrder('ipv4first')

const pair = process.argv[2]
const mode = process.argv[3] || 'ping'
if (!pair) { console.error('需要配对串'); process.exit(1) }

const u = new URL(pair.replace('arsnova://pair', 'http://x'))
const relay = u.searchParams.get('relay').replace(/\/+$/, '')
const ch = u.searchParams.get('ch')
const KEY = Buffer.from(u.searchParams.get('key'), 'base64')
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
const cmd = mode === 'agent'
  ? { id, type: 'agent', agent: 'claude', prompt: '只回答两个字：收到' }
  : mode === 'sh'
    ? { id, type: 'sh', cmd: 'node -e "console.log(1+1)"', timeoutMs: 20000 }
    : { id, type: 'ping' }

const since0 = Math.floor(Date.now() / 1000)
await fetch(`${relay}/${UP}`, { method: 'POST', body: seal(cmd) })
console.log('已发送', JSON.stringify(cmd).slice(0, 90))

const deadline = Date.now() + 120_000
while (Date.now() < deadline) {
  const r = await fetch(`${relay}/${DOWN}/json?poll=1&since=${since0}`)
  const text = await r.text()
  for (const line of text.split('\n')) {
    if (!line.trim()) continue
    let m; try { m = JSON.parse(line) } catch { continue }
    if (m.event !== 'message' || !m.message) continue
    let res; try { res = open(m.message) } catch { continue }
    if (res.id !== id) continue
    console.log('收到回复：', JSON.stringify(res).slice(0, 600))
    process.exit(0)
  }
  await new Promise((r) => setTimeout(r, 1200))
}
console.log('超时：没等到回复')
process.exit(2)
