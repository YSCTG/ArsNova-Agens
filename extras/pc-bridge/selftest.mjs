#!/usr/bin/env node
/**
 * 电脑端的自检：不开手机，自己把「配对 → 握手 → 派任务」这条链跑一遍。
 *
 * 为什么要有它：配对链上有几处只有真跑才发现的问题 ——
 *   · 配对码 10 分钟过期后页面还显示旧码（已修，但会回来）
 *   · 配对串里 base64 的 + 在 query 里被解成空格，密钥坏掉
 *   · 中继只保留最近的消息，取码要用 poll
 *
 * 用法：node selftest.mjs
 * 退出码 0 = 全过。
 */
import { spawn } from 'node:child_process'
import http from 'node:http'
import { setTimeout as sleep } from 'node:timers/promises'

/** 用 node:http 发一个能自定义 Host 头的 GET（测 DNS rebinding 防护用）。 */
function rawGet(path, headers) {
  return new Promise((resolve, reject) => {
    const u = new URL(BASE)
    const r = http.request({ hostname: u.hostname, port: u.port, path, method: 'GET', headers }, (res) => {
      let b = ''
      res.on('data', (d) => { b += d })
      res.on('end', () => resolve({ status: res.statusCode, body: b }))
    })
    r.on('error', reject)
    r.end()
  })
}

// 端口交给系统分配（0），从面板日志里读实际端口 —— 固定端口会撞上残留进程
let BASE = ''
let pass = 0
let fail = 0

function ok(name, extra = '') {
  pass++
  console.log(`  ✓ ${name}${extra ? ' — ' + extra : ''}`)
}
function bad(name, why) {
  fail++
  console.log(`  ✗ ${name} — ${why}`)
}

async function main() {
  console.log('ArsNova Bridge 自检\n')

  const child = spawn(process.execPath, ['arsnova-node.mjs', '--panel', '--port', '0'], {
    stdio: ['ignore', 'pipe', 'pipe'],
    env: { ...process.env },
  })
  let out = ''
  child.stdout.on('data', (d) => { out += d })
  child.stderr.on('data', (d) => { out += d })

  try {
    // 从日志里读出系统分配的端口
    for (let i = 0; i < 60 && !BASE; i++) {
      await sleep(200)
      const m = out.match(/面板：http:\/\/127\.0\.0\.1:(\d+)\//)
      if (m) BASE = `http://127.0.0.1:${m[1]}`
    }
    if (!BASE) throw new Error('面板没起来（没拿到端口）：' + out.slice(-300))

    let page = ''
    for (let i = 0; i < 40; i++) {
      await sleep(250)
      try {
        const r = await fetch(BASE + '/')
        if (r.ok) { page = await r.text(); break }
      } catch {}
    }
    if (!page) throw new Error('面板起来了但页面打不开：' + out.slice(-300))
    ok('面板起来了', `${BASE}/`)

    // 1) 页面上有码
    const m = page.match(/id="code">([A-Z0-9]{8})</)
    if (!m) throw new Error('页面上没有配对码')
    const code = m[1]
    ok('页面显示 8 位码', code)

    // 2) 页面上有二维码，且里面是全形码（svg 里要有 path）
    if (!page.includes('<svg') || !/M\d+ \d+h1v1h-1z/.test(page)) {
      bad('二维码已渲染', '没有找到 svg 路径')
    } else {
      ok('二维码已渲染')
    }

    // 3) 码能从中继换回配对串（手机扫码后做的事）
    let pair = ''
    for (let i = 0; i < 20; i++) {
      const r = await fetch(`https://ntfy.sh/arsnova-pair-${code}/json?poll=1&since=all`)
      const text = await r.text()
      for (const line of text.split('\n')) {
        if (!line.trim().startsWith('{')) continue
        try {
          const j = JSON.parse(line)
          if (String(j.message || '').startsWith('arsnova://pair')) { pair = j.message; break }
        } catch {}
      }
      if (pair) break
      await sleep(500)
    }
    if (!pair) bad('码能换回配对串', '中继上没有该码的消息')
    else if (!/[?&]ch=[0-9a-f]+/.test(pair) || !/[?&]key=[^&]+/.test(pair)) {
      bad('码能换回配对串', '配对串缺 ch 或 key：' + pair.slice(0, 60))
    } else ok('码能换回配对串', 'ch 与 key 都在')

    // 4) 用这条串握手
    if (pair) {
      const { relayClient } = await import('./selftest-client.mjs')
      const r = await relayClient(pair, { type: 'ping' }, 25_000)
      if (r && r.ok) ok('握手成功', `电脑 ${r.name}，可指挥 ${(r.agents || []).join('、') || '（无）'}`)
      else bad('握手成功', JSON.stringify(r).slice(0, 120))
    }

    // 4.5) 面板防护：伪造 Host（DNS rebinding）与无令牌 GET /new 都应被拒
    const tm = page.match(/X-ArsNova-Token':'([0-9a-f]+)'/)
    if (!tm) throw new Error('页面上没有操作令牌')
    const T = tm[1]
    const evil = await rawGet('/', { Host: 'evil.example' })
    if (evil.status === 403) ok('伪造 Host 被拒（防 DNS rebinding）')
    else bad('伪造 Host 被拒', 'HTTP ' + evil.status)
    const noAuth = await fetch(BASE + '/new')
    if (noAuth.status === 403) ok('GET /new 无令牌被拒（防 CSRF）')
    else bad('GET /new 无令牌被拒', 'HTTP ' + noAuth.status)

    // 5) 换码：POST /new（带令牌）之后应该是一个不同的码
    await fetch(BASE + '/new', { method: 'POST', headers: { 'X-ArsNova-Token': T } })
    const page2 = await (await fetch(BASE + '/')).text()
    const m2 = page2.match(/id="code">([A-Z0-9]{8})</)
    if (!m2) bad('能换一个配对码', '/new 之后没有码')
    else if (m2[1] === code) bad('能换一个配对码', '换完还是原来的码')
    else ok('能换一个配对码', `${code} → ${m2[1]}`)

    // 6) 自启脚本能生成（POST + 令牌）
    const ar = await fetch(BASE + '/autostart', { method: 'POST', headers: { 'X-ArsNova-Token': T } })
    if (ar.ok) ok('能生成开机自启脚本')
    else bad('能生成开机自启脚本', 'HTTP ' + ar.status)

  } catch (e) {
    bad('整体流程', e.message)
  } finally {
    child.kill()
  }

  console.log(`\n${pass} 通过，${fail} 失败`)
  process.exit(fail === 0 ? 0 : 1)
}

main()
