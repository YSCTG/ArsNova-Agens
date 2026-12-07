#!/usr/bin/env node
/**
 * arsnova-node · 电脑端桥
 *
 * 让手机上的 ArsNova Agens 在**任何网络**下指挥这台电脑：
 *   · 跑命令（白名单）
 *   · 起任意 Agent（Claude Code / Codex / 任何能非交互跑起来的 CLI）
 *   · 读写文件、git
 *
 * 怎么跨网络：两端都只做**出站**连接，消息经一个公共中继（默认 ntfy.sh）转手。
 * 中继只看到密文 —— 加密密钥在配对时通过二维码/一段文本离线传递，从不经过中继。
 *
 * 用法：
 *   node arsnova-node.mjs            # 首次会打印配对串，之后照常运行
 *   node arsnova-node.mjs --print    # 只打印配对串
 *   node arsnova-node.mjs --relay https://ntfy.sh
 */

import { spawn } from 'node:child_process'
import { createCipheriv, createDecipheriv, randomBytes } from 'node:crypto'
import { existsSync, mkdirSync, readFileSync, readdirSync, statSync, writeFileSync } from 'node:fs'
import { homedir } from 'node:os'
import { dirname, isAbsolute, join, resolve } from 'node:path'

// ---------------------------------------------------------------- 配置

const HOME = join(homedir(), '.arsnova')
const CONF = join(HOME, 'node.json')

const argv = process.argv.slice(2)
const argOf = (name, dflt) => {
  const i = argv.indexOf(name)
  return i >= 0 && argv[i + 1] ? argv[i + 1] : dflt
}
const RELAY = argOf('--relay', 'https://ntfy.sh').replace(/\/+$/, '')

function loadOrCreate() {
  if (existsSync(CONF)) {
    try { return JSON.parse(String(readFileSync(CONF, 'utf8'))) } catch {}
  }
  mkdirSync(HOME, { recursive: true })
  const conf = {
    channel: randomBytes(12).toString('hex'),          // 频道名（也是中继上的主题）
    key: randomBytes(32).toString('base64'),           // 对称密钥，配对时带过去
    name: process.env.COMPUTERNAME || 'PC',
    createdAt: Date.now(),
  }
  writeFileSync(CONF, JSON.stringify(conf, null, 2))
  return conf
}
const conf = loadOrCreate()
const UP = `arsnova-${conf.channel}-up`     // 手机 → 电脑
const DOWN = `arsnova-${conf.channel}-down` // 电脑 → 手机

const pairString = () =>
  `arsnova://pair?relay=${encodeURIComponent(RELAY)}&ch=${conf.channel}` +
  `&key=${encodeURIComponent(conf.key)}&name=${encodeURIComponent(conf.name)}`

// ---------------------------------------------------------------- 加密

const KEY = Buffer.from(conf.key, 'base64')

function seal(obj) {
  const iv = randomBytes(12)
  const c = createCipheriv('aes-256-gcm', KEY, iv)
  c.setAAD(Buffer.from(conf.channel))
  const ct = Buffer.concat([c.update(JSON.stringify(obj), 'utf8'), c.final()])
  return Buffer.concat([iv, c.getAuthTag(), ct]).toString('base64')
}

function open(b64) {
  const raw = Buffer.from(String(b64), 'base64')
  const d = createDecipheriv('aes-256-gcm', KEY, raw.subarray(0, 12))
  d.setAAD(Buffer.from(conf.channel))
  d.setAuthTag(raw.subarray(12, 28))
  const pt = Buffer.concat([d.update(raw.subarray(28)), d.final()])
  return JSON.parse(pt.toString('utf8'))
}

// ---------------------------------------------------------------- 中继

/** 发一条消息。网络抖动很常见，失败重试三次再放弃。 */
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
}

/**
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
        while ((nl = buf.indexOf('\n')) >= 0) {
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

const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const log = (...a) => console.log(`[${new Date().toLocaleTimeString()}]`, ...a)

// ---------------------------------------------------------------- Agent 表

/**
 * 「指挥任何 Agent」靠的就是这张表：每个 Agent 一条非交互命令行。
 * 用通配符发现可执行文件，因为 Claude Code / Codex 都装在带版本号的目录里。
 */
const AGENTS = {
  claude: {
    // C:\Users\x\AppData\Local\Claude-3p\claude-code\<ver>\<hash>\claude.exe
    glob: join(process.env.LOCALAPPDATA || '', 'Claude-3p', 'claude-code'),
    exe: 'claude.exe',
    args: (prompt) => ['-p', prompt],
    label: 'Claude Code',
  },
  codex: {
    // C:\Users\x\AppData\Local\OpenAI\Codex\bin\<hash>\codex.exe
    glob: join(process.env.LOCALAPPDATA || '', 'OpenAI', 'Codex', 'bin'),
    exe: 'codex.exe',
    args: (prompt) => ['exec', prompt],
    label: 'Codex',
  },
  dsh: { glob: null, exe: 'dsh', args: (p) => ['run', p], label: 'DSH' },
  gemini: { glob: null, exe: 'gemini', args: (p) => ['-p', p], label: 'Gemini CLI' },
  aider: { glob: null, exe: 'aider', args: (p) => ['--message', p], label: 'Aider' },
}

function newestUnder(dir, exe) {
  let best = null
  const walk = (d, depth) => {
    if (depth > 3 || !existsSync(d)) return
    let items = []
    try { items = readdirSync(d) } catch { return }
    for (const it of items) {
      const p = join(d, it)
      let st
      try { st = statSync(p) } catch { continue }
      if (st.isDirectory()) walk(p, depth + 1)
      else if (it.toLowerCase() === exe) {
        if (!best || st.mtimeMs > best.mtimeMs) best = { path: p, mtimeMs: st.mtimeMs }
      }
    }
  }
  walk(dir, 0)
  return best ? best.path : null
}

function which(exe) {
  const dirs = (process.env.PATH || '').split(process.platform === 'win32' ? ';' : ':')
  for (const d of dirs) {
    for (const ext of process.platform === 'win32' ? ['.cmd', '.exe', ''] : ['']) {
      const p = join(d, exe + ext)
      if (existsSync(p)) return p
    }
  }
  return null
}

function resolveAgent(name) {
  const a = AGENTS[name]
  if (!a) return null
  const fromGlob = a.glob ? newestUnder(a.glob, a.exe) : null
  return fromGlob || which(a.exe.replace(/\.exe$/, ''))
}

/** 这台电脑上真的能用的 Agent。 */
function availableAgents() {
  const out = []
  for (const k of Object.keys(AGENTS)) {
    const p = resolveAgent(k)
    if (p) out.push({ id: k, label: AGENTS[k].label, path: p })
  }
  return out
}

// ---------------------------------------------------------------- 命令白名单

/**
 * 白名单按命令头匹配。默认只放"干活不破坏"的：
 * git / npm / node / python / 构建工具 / 只读系统命令。
 * 破坏性的（rm、del、format、shutdown、reg、curl 上传凭据…）一律拒绝。
 */
const ALLOW = [
  'git', 'npm', 'npx', 'pnpm', 'yarn', 'node', 'python', 'python3', 'pip', 'uv',
  'tsc', 'vitest', 'jest', 'pytest', 'cargo', 'go', 'dotnet', 'mvn', 'gradle', 'java', 'javac',
  'ls', 'dir', 'cat', 'type', 'head', 'tail', 'wc', 'find', 'grep', 'rg', 'sed', 'awk',
  'echo', 'pwd', 'cd', 'mkdir', 'cp', 'copy', 'mv', 'move', 'touch', 'stat', 'tree',
  'where', 'which', 'whoami', 'date', 'uname', 'tasklist', 'get-process',
  'code', 'notepad',
]
const DENY = [
  'rm', 'rmdir', 'del', 'erase', 'format', 'diskpart', 'shutdown', 'reboot',
  'reg', 'regedit', 'sc', 'net', 'netsh', 'runas', 'takeown', 'icacls',
  'sudo', 'su', 'chmod', 'chown', 'dd', 'mkfs', 'cipher', 'vssadmin', 'wmic',
  'curl', 'wget', 'invoke-webrequest', 'certutil', 'bitsadmin',
  'taskkill', 'kill', 'pkill', 'stop-process',
]

function checkCommand(cmd) {
  const first = String(cmd || '').trim().split(/\s+/)[0] || ''
  const base = first.replace(/\.exe$/i, '').replace(/^.*[\\/]/, '').toLowerCase()
  if (!base) return '空命令'
  if (DENY.includes(base)) return `拒绝：${base} 在黑名单里`
  const dashes = String(cmd)
  if (/--no-preserve-root|>\s*\/dev\/sd|(?<![\w-])-rf\s+\//.test(dashes)) return '拒绝：看起来像危险参数'
  if (!ALLOW.includes(base)) return `拒绝：${base} 不在白名单（要加就改脚本里的 ALLOW）`
  return null
}

// ---------------------------------------------------------------- 执行

const running = new Map() // taskId → {child, out, startedAt, meta}

function runShell(cmd, cwd, timeoutMs) {
  return new Promise((done) => {
    const child = spawn(cmd, { cwd, shell: true, windowsHide: true })
    let out = ''
    const cap = 200_000
    const push = (b) => { if (out.length < cap) out += b.toString('utf8') }
    child.stdout.on('data', push)
    child.stderr.on('data', push)
    const timer = setTimeout(() => { try { child.kill() } catch {} }, timeoutMs || 120_000)
    child.on('close', (code) => { clearTimeout(timer); done({ code: code ?? -1, out }) })
    child.on('error', (e) => { clearTimeout(timer); done({ code: -1, out: String(e.message || e) }) })
  })
}

function runAgent(name, prompt, cwd) {
  return new Promise((done) => {
    const exe = resolveAgent(name)
    if (!exe) return done({ code: -1, out: `这台电脑上没有 ${name}（或没找到可执行文件）` })
    const args = AGENTS[name].args(prompt)
    const child = spawn(exe, args, { cwd, windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] })
    let out = ''
    const cap = 200_000
    const push = (b) => { if (out.length < cap) out += b.toString('utf8') }
    child.stdout.on('data', push)
    child.stderr.on('data', push)
    const timer = setTimeout(() => { try { child.kill() } catch {} }, 30 * 60_000)
    child.on('close', (code) => { clearTimeout(timer); done({ code: code ?? -1, out }) })
    child.on('error', (e) => { clearTimeout(timer); done({ code: -1, out: String(e.message || e) }) })
  })
}

// ---------------------------------------------------------------- 分发

async function handle(raw) {
  let req
  try { req = open(raw) } catch (e) {
    log('收到一条解不开的消息（可能是别人的配对串）：' + e.message)
    return
  }
  const { id, type } = req
  if (!id || !type) return
  log(`→ ${type} ${id.slice(0, 8)}`)

  // 中继单条消息有大小上限（ntfy 默认 4KB），太长就截断 ——
  // 宁可让手机看到"…(截断)"，也不要整条发不出去。
  const reply = (ok, text, extra = {}) => {
    let t = String(text ?? '')
    if (t.length > 2500) t = t.slice(0, 2500) + '\n…(结果过长已截断)'
    return publish(DOWN, seal({ id, ok, text: t, ...extra }))
  }

  try {
    if (type === 'ping') {
      return reply(true, 'pong', { agents: availableAgents().map((a) => a.id), name: conf.name })
    }

    if (type === 'sh') {
      const bad = checkCommand(req.cmd)
      if (bad) return reply(false, bad)
      const r = await runShell(req.cmd, req.cwd ? resolve(req.cwd) : homedir(), req.timeoutMs)
      return reply(r.code === 0, r.out || '(无输出)', { code: r.code })
    }

    if (type === 'agent') {
      const name = req.agent || 'claude'
      if (!AGENTS[name]) return reply(false, `不认识的 agent：${name}（可用：${Object.keys(AGENTS).join(', ')}）`)
      const r = await runAgent(name, req.prompt || '', req.cwd ? resolve(req.cwd) : homedir())
      return reply(r.code === 0, r.out || '(无输出)', { code: r.code })
    }

    if (type === 'files') {
      const p = req.path && req.path.trim() ? resolve(req.path) : homedir()
      if (req.op === 'list') {
        const items = readdirSync(p).slice(0, 200).map((n) => {
          const f = join(p, n)
          let st; try { st = statSync(f) } catch { return `${n} ?` }
          return `${st.isDirectory() ? 'd' : '-'} ${String(st.size).padStart(9)} ${n}`
        })
        return reply(true, items.join('\n') || '(空目录)')
      }
      if (req.op === 'read') {
        const s = readFileSync(p, 'utf8')
        return reply(true, s.length > 100_000 ? s.slice(0, 100_000) + '\n…(截断)' : s)
      }
      if (req.op === 'write') {
        mkdirSync(dirname(p), { recursive: true })
        writeFileSync(p, req.content ?? '', 'utf8')
        return reply(true, `已写入 ${p}（${String(req.content ?? '').length} 字符）`)
      }
      return reply(false, 'op 只支持 list / read / write')
    }

    if (type === 'git') {
      const cwd = req.cwd ? resolve(req.cwd) : homedir()
      const sub = { status: 'status --short --branch', diff: 'diff --stat', log: 'log --oneline -15' }[req.op]
      const cmd = req.op === 'commit' ? `git add -A && git commit -m ${JSON.stringify(req.message || 'update')}`
        : req.op === 'push' ? 'git push' : req.op === 'pull' ? 'git pull --rebase' : `git ${sub}`
      const r = await runShell(cmd, cwd, 120_000)
      return reply(r.code === 0, r.out || '(无输出)', { code: r.code })
    }

    return reply(false, `不认识的 type：${type}`)
  } catch (e) {
    return reply(false, '执行出错：' + (e && e.message ? e.message : String(e)))
  }
}

// ---------------------------------------------------------------- 启动

if (argv.includes('--print')) {
  console.log(pairString())
  process.exit(0)
}

console.log('')
console.log('  arsnova-node · 电脑端已启动')
console.log('  ─────────────────────────────────────────────')
console.log('  中继：' + RELAY)
console.log('  这台电脑：' + conf.name)
const ags = availableAgents()
console.log('  可指挥的 Agent：' + (ags.length ? ags.map((a) => `${a.label}(${a.id})`).join('、') : '（一个都没找到）'))
console.log('')
console.log('  配对串（粘到手机 App「添加电脑」）：')
console.log('  ' + pairString())
console.log('')
console.log('  等手机连进来…（Ctrl+C 退出）')
console.log('')

subscribe(UP, handle)
