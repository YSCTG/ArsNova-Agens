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
 * 中继只看到密文 —— 但配对码路径例外：面板 / --code 会把整条配对串（含密钥）明文发到
 * `arsnova-pair-<码>` 主题供手机取回（已知缺口，见 docs/05-pc-bridge.md「安全边界」）。
 * 想完全不经过中继：用 --print 打印整条配对串，手工粘进手机。
 *
 * 用法：
 *   node arsnova-node.mjs            # 首次会打印配对串，之后照常运行
 *   node arsnova-node.mjs --print    # 只打印配对串
 *   node arsnova-node.mjs --relay https://ntfy.sh
 */

import { spawn } from 'node:child_process'
import dns from 'node:dns'
import qrcode from 'qrcode-generator'

// 有些网络解析出 IPv6 但走不通，Node 会先试 IPv6 然后整体超时
// （表现为 "fetch failed"，而 curl/PowerShell 却是好的）。强制 IPv4 优先。
dns.setDefaultResultOrder('ipv4first')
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
  for (let i = 0; i < 5; i++) {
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
    await sleep(800 * Math.pow(2, i))   // 0.8s, 1.6s, 3.2s, 6.4s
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

// ---------------------------------------------------------------- 任务队列

/**
 * 长任务不能占着一次往返等：手机那边最多等两分钟，而一次 Agent 任务可能跑二十分钟。
 * 所以任务在电脑上跑，状态写盘，手机用 pc_task 回来问。
 */
const TASKS_DIR = join(HOME, 'tasks')
mkdirSync(TASKS_DIR, { recursive: true })
const tasks = new Map()   // id → { id, type, status, out, code, startedAt, endedAt }

function taskPath(id) { return join(TASKS_DIR, id + '.json') }

function saveTask(t) {
  try {
    writeFileSync(taskPath(t.id), JSON.stringify({
      id: t.id, type: t.type, status: t.status, code: t.code,
      out: (t.out || '').slice(-8000), startedAt: t.startedAt, endedAt: t.endedAt,
    }, null, 2))
  } catch {}
}

function loadTask(id) {
  if (tasks.has(id)) return tasks.get(id)
  try {
    const t = JSON.parse(readFileSync(taskPath(id), 'utf8'))
    tasks.set(id, t)
    return t
  } catch { return null }
}

/** 后台跑一个 Promise，把状态写进队列。 */
function background(id, type, run) {
  const t = { id, type, status: 'running', out: '', code: null, startedAt: Date.now(), endedAt: null }
  tasks.set(id, t)
  saveTask(t)
  run()
    .then((r) => {
      t.status = r.code === 0 ? 'done' : 'failed'
      t.out = r.out
      t.code = r.code
      t.endedAt = Date.now()
    })
    .catch((e) => {
      t.status = 'failed'
      t.out = String(e && e.message ? e.message : e)
      t.endedAt = Date.now()
    })
    .finally(() => saveTask(t))
  return id
}

// ---------------------------------------------------------------- HANDOFF

const HANDOFF_NAME = 'HANDOFF.md'

/** 手机那头传过来的路径可能带双反斜杠，先规整再 resolve。 */
function cleanPath(p) {
  if (!p) return p
  return String(p).replace(/\\\\/g, '\\')
}

function handoffPath(cwd) { return join(cwd, HANDOFF_NAME) }

function readHandoff(cwd) {
  try { return readFileSync(handoffPath(cwd), 'utf8') } catch { return '' }
}

/**
 * 任务接力的约定：同一时间只有一方持有工作区。
 * 写的时候带上"谁在跑"，另一端看到就不会抢。
 */
function writeHandoff(cwd, content) {
  const body = content.includes('#')
    ? content
    : `# HANDOFF\n\n## 目标\n${content}\n\n## 已完成\n\n## 下一步\n\n## 已知坑\n\n## 谁在跑\n（手机 · ${new Date().toISOString()}）\n`
  writeFileSync(handoffPath(cwd), body, 'utf8')
  return body
}

// ---------------------------------------------------------------- 命令白名单

/**
 * 白名单按命令头匹配。默认只放"干活不破坏"的：
 * git / npm / node / python / 构建工具 / 只读系统命令。
 * 破坏性的（rm、del、format、shutdown、reg、curl 上传凭据…）一律拒绝。
 *
 * 注意：白名单不是对抗恶意代码的安全边界 —— node / python / npm / npx 这类解释器
 * 放行本身就等于允许执行任意代码。它防的是"手滑 + 提示注入诱导出的破坏性单条命令"；
 * 命令不再交给 shell 解释（shell:false + argv 数组），所以 && | ; > < $() 反引号都用不了。
 * 真正的信任边界是配对密钥：拿到配对串 = 能指挥这台电脑。
 */
const ALLOW = [
  'git', 'npm', 'npx', 'pnpm', 'yarn', 'node', 'python', 'python3', 'pip', 'uv',
  'tsc', 'vitest', 'jest', 'pytest', 'cargo', 'go', 'dotnet', 'mvn', 'gradle', 'java', 'javac',
  'ls', 'dir', 'cat', 'type', 'head', 'tail', 'wc', 'find', 'grep', 'rg', 'sed', 'awk',
  'echo', 'pwd', 'mkdir', 'cp', 'copy', 'mv', 'move', 'touch', 'stat', 'tree',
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

/**
 * 把一条命令拆成 argv（支持单/双引号；双引号里 \" \\ 转义）。
 * 裸的 shell 元字符直接拒绝：命令不再交给 shell 解释，所以组合/重定向/展开语法全不支持
 * （以前 shell:true 时 `git status && del ...`、`echo x | curl ...` 能绕过白名单）。
 */
function parseCommand(cmd) {
  const s = String(cmd ?? '')
  if (/[\r\n]/.test(s)) return { error: '拒绝：命令里不能有换行（一次只跑一条命令）' }
  const argv = []
  let cur = ''
  let quote = 0   // 0=裸 1=单引号 2=双引号
  let has = false
  const bad = '&|;<>`$()'
  for (let i = 0; i < s.length; i++) {
    const ch = s[i]
    if (quote === 1) {
      if (ch === "'") quote = 0
      else cur += ch
      continue
    }
    if (quote === 2) {
      if (ch === '"') { quote = 0; continue }
      if (ch === '\\' && (s[i + 1] === '"' || s[i + 1] === '\\')) { cur += s[++i]; continue }
      cur += ch
      continue
    }
    if (ch === ' ' || ch === '\t') {
      if (has) { argv.push(cur); cur = ''; has = false }
      continue
    }
    if (ch === "'") { quote = 1; has = true; continue }
    if (ch === '"') { quote = 2; has = true; continue }
    if (bad.includes(ch)) {
      return { error: `拒绝：命令里有 shell 符号「${ch}」——只支持单条命令（不支持 && | ; > < $() 反引号）` }
    }
    cur += ch
    has = true
  }
  if (quote !== 0) return { error: '拒绝：引号没有闭合' }
  if (has) argv.push(cur)
  if (!argv.length || !argv[0]) return { error: '空命令' }
  return { argv }
}

/** 命令头（去路径、去 .exe/.cmd/.bat、小写）查黑/白名单。 */
function checkProgram(prog) {
  const base = String(prog || '').replace(/^.*[\\/]/, '').replace(/\.(exe|cmd|bat)$/i, '').toLowerCase()
  if (!base) return '空命令'
  if (DENY.includes(base)) return `拒绝：${base} 在黑名单里`
  if (!ALLOW.includes(base)) return `拒绝：${base} 不在白名单（要加就改脚本里的 ALLOW）`
  return null
}

/** 危险参数的黑名单正则（对拆好的 argv 拼回去再查一遍）。 */
function dangerousArgs(argv) {
  const whole = argv.join(' ')
  return /--no-preserve-root|>\s*\/dev\/sd|(?<![\w-])-rf\s+\//.test(whole)
    ? '拒绝：看起来像危险参数' : null
}

/** 在 PATH 里找可执行文件；Windows 优先 .exe，找不到再看 .cmd/.bat（npm/npx 是 .cmd 包装器）。 */
function findExe(prog) {
  const win = process.platform === 'win32'
  if (prog.includes('/') || prog.includes('\\') || (win && /^[A-Za-z]:/.test(prog))) {
    try { return existsSync(prog) && statSync(prog).isFile() ? prog : null } catch { return null }
  }
  // Windows 上不要裸名：nodejs 安装目录里有个无扩展名的 npm（Unix shell 脚本），
  // 真正的可执行包装器是 npm.cmd。顺序：.exe → .com → .cmd → .bat。
  const exts = win ? ['.exe', '.com', '.cmd', '.bat'] : ['']
  const dirs = (process.env.PATH || '').split(win ? ';' : ':')
  for (const d of dirs) {
    if (!d) continue
    for (const ext of exts) {
      const p = join(d, prog + ext)
      try { if (existsSync(p) && statSync(p).isFile()) return p } catch {}
    }
  }
  return null
}

/** .cmd/.bat 的参数只允许安全字符（cmd.exe 的转义规则太坑，含可疑字符直接拒绝）。 */
function cmdSafeArg(a) {
  return !/["%\r\n!^&|<>()]/.test(a)
}

// ---------------------------------------------------------------- 执行

const running = new Map() // taskId → {child, out, startedAt, meta}

/** 以 argv 数组直接执行（不经过 shell）。 */
function runArgv(argv, cwd, timeoutMs) {
  return new Promise((done) => {
    // Windows 上 cwd 不存在时，Node 报的是 "spawn cmd.exe ENOENT"，
    // 看起来像 shell 坏了。先自己检查，给人一句人话。
    try {
      if (cwd && !statSync(cwd).isDirectory()) {
        return done({ code: -1, out: `目录不存在：${cwd}` })
      }
    } catch {
      return done({ code: -1, out: `目录不存在：${cwd}` })
    }
    const exe = findExe(argv[0])
    if (!exe) {
      return done({ code: -1, out: `找不到命令：${argv[0]}（当前 PATH 里没有；Windows 上 cmd 内建命令如 dir/type/copy 不支持）` })
    }
    let child
    if (process.platform === 'win32' && /\.(cmd|bat)$/i.test(exe)) {
      // .cmd 只能经 cmd.exe 跑：所有参数必须过白字集，再逐个加双引号，整条命令用 /s /c 的引号规则包起来
      if (!argv.slice(1).every(cmdSafeArg)) {
        return done({ code: -1, out: '拒绝：.cmd 包装器命令的参数里含 cmd.exe 特殊字符（" % ! ^ & | < > ( )）' })
      }
      const line = `"${exe}"` + argv.slice(1).map((a) => ' "' + a + '"').join('')
      const comspec = process.env.ComSpec || 'cmd.exe'
      // windowsVerbatimArguments：cmd.exe 不认 Node 默认给引号加的 \" 转义，必须原样传命令行
      child = spawn(comspec, ['/d', '/s', '/c', `"${line}"`], {
        cwd, windowsHide: true, windowsVerbatimArguments: true, stdio: ['ignore', 'pipe', 'pipe'],
      })
    } else {
      child = spawn(exe, argv.slice(1), { cwd, windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] })
    }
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
      const p = parseCommand(req.cmd)
      if (p.error) return reply(false, p.error)
      const badProg = checkProgram(p.argv[0])
      if (badProg) return reply(false, badProg)
      const badArg = dangerousArgs(p.argv)
      if (badArg) return reply(false, badArg)
      const r = await runArgv(p.argv, req.cwd ? resolve(cleanPath(req.cwd)) : homedir(), req.timeoutMs)
      return reply(r.code === 0, r.out || '(无输出)', { code: r.code })
    }

    if (type === 'agents') {
      const list = availableAgents()
      return reply(true, list.map((a) => `${a.id}\t${a.label}\t${a.path}`).join('\n') || '(一个都没找到)')
    }

    if (type === 'agent' || type === 'agent_async') {
      const name = req.agent || 'claude'
      if (!AGENTS[name]) return reply(false, `不认识的 agent：${name}（可用：${Object.keys(AGENTS).join(', ')}）`)
      const cwd = req.cwd ? resolve(cleanPath(req.cwd)) : homedir()

      // 任务接力：把上一轮留下的 HANDOFF.md 拼在提示词前面，
      // 接谁的活、做到哪、下一步是什么，Agent 一眼看到。
      let prompt = req.prompt || ''
      if (req.handoff !== false) {
        const h = readHandoff(cwd)
        if (h.trim()) prompt = `【接手说明 HANDOFF.md】\n${h}\n\n【这次的任务】\n${prompt}`
      }

      // 异步形态：立刻返回 id，任务在后台跑，手机用 pc_task 回来问
      if (type === 'agent_async' || req.wait === 0) {
        const tid = req.id
        background(tid, 'agent:' + name, () => runAgent(name, prompt, cwd))
        return reply(true, `已派给 ${AGENTS[name].label}（任务 ${tid}）\n它跑完用 pc_task 查结果。`, { taskId: tid })
      }

      const r = await runAgent(name, prompt, cwd)
      return reply(r.code === 0, r.out || '(无输出)', { code: r.code })
    }

    if (type === 'task') {
      const t = loadTask(req.taskId)
      if (!t) return reply(false, `没有这个任务：${req.taskId}`)
      const body = t.out || '(还没有输出)'
      return reply(true, `任务 ${t.id}\n状态：${t.status}${t.code !== null ? ' · 退出码 ' + t.code : ''}` +
        `\n用时：${t.endedAt ? Math.round((t.endedAt - t.startedAt) / 1000) + 's' : Math.round((Date.now() - t.startedAt) / 1000) + 's（还在跑）'}` +
        `\n────\n${body}`, { status: t.status, taskDone: t.status !== 'running' })
    }

    if (type === 'handoff') {
      const cwd = req.cwd ? resolve(cleanPath(req.cwd)) : homedir()
      if (req.op === 'read') {
        const h = readHandoff(cwd)
        return reply(true, h || `（${cwd} 里没有 ${HANDOFF_NAME}）`)
      }
      const body = writeHandoff(cwd, req.content || '')
      return reply(true, `已写入 ${handoffPath(cwd)}\n────\n${body}`)
    }

    if (type === 'files') {
      const p = req.path && req.path.trim() ? resolve(cleanPath(req.path)) : homedir()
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
      const cwd = req.cwd ? resolve(cleanPath(req.cwd)) : homedir()
      // 全部走 argv 数组（不经 shell）：commit message 原样作为参数传给 git，
      // 以前 `git commit -m ${JSON.stringify(msg)}` 交给 shell：引号里的 & / $(...) 能注入任意命令。
      const steps = req.op === 'commit'
        ? [['add', '-A'], ['commit', '-m', String(req.message || 'update')]]
        : req.op === 'push' ? [['push']]
        : req.op === 'pull' ? [['pull', '--rebase']]
        : req.op === 'status' ? [['status', '--short', '--branch']]
        : req.op === 'diff' ? [['diff', '--stat']]
        : req.op === 'log' ? [['log', '--oneline', '-15']]
        : null
      if (!steps) return reply(false, 'op 只支持 status / diff / log / commit / push / pull')
      let out = ''
      let code = 0
      for (const a of steps) {
        const r = await runArgv(['git', ...a], cwd, 120_000)
        out += r.out || ''
        code = r.code
        if (code !== 0) break
      }
      return reply(code === 0, out || '(无输出)', { code })
    }

    return reply(false, `不认识的 type：${type}`)
  } catch (e) {
    return reply(false, '执行出错：' + (e && e.message ? e.message : String(e)))
  }
}

// ---------------------------------------------------------------- 本地面板

/**
 * 给"双击 exe"的用户看的面板。
 *
 * 终端对普通人就是黑魔法：一行行日志滚过去，配对码夹在中间。
 * 所以默认开一个本地网页，把配对码放大、把"下一步"写成一句话。
 */
/**
 * 开机自启：生成两个一次性的 cmd，放在 exe 旁边，双击即可。
 *
 * 为什么不在程序里直接写注册表：未签名程序在部分机器上会被受控文件夹访问
 * 或令牌限制挡住（实测 EPERM / 拒绝访问）。用户自己双击的 cmd 拥有完整权限。
 */
function autostartOn() {
  try { return existsSync(join(dirname(process.execPath), "已开启自启.cmd")) } catch { return false }
}

function writeAutostartHelpers() {
  // 优先放在 exe 旁边（用户一眼能看到）；放在 Program Files 之类只读位置时
  // 退到 %APPDATA%\ArsNova，并把实际路径写在面板上。
  const dirs = [dirname(process.execPath), join(process.env.APPDATA || '', 'ArsNova')]
  for (const dir of dirs) {
    try {
      if (!existsSync(dir)) mkdirSync(dir, { recursive: true })
      const exe = process.execPath
      writeFileSync(join(dir, "安装自启.cmd"),
        `@echo off\r\nreg add "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run" /v ArsNovaBridge /t REG_SZ /d "${exe}" /f\r\necho 已设置开机自启，按任意键关闭。\r\npause\r\n`, "utf8")
      writeFileSync(join(dir, "取消自启.cmd"),
        `@echo off\r\nreg delete "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run" /v ArsNovaBridge /f\r\necho 已取消开机自启，按任意键关闭。\r\npause\r\n`, "utf8")
      log("自启脚本已写到 " + dir)
      return dir
    } catch (e) {
      log("自启脚本写不进 " + dir + "：" + e.message)
    }
  }
  return ''
}

/** 把一个短链接画成二维码（内联 SVG，不依赖外部服务）。 */
function qrSvg(text) {
  try {
    const q = qrcode(0, 'M')
    q.addData(text)
    q.make()
    const n = q.getModuleCount()
    let path = ''
    for (let r = 0; r < n; r++) {
      for (let c = 0; c < n; c++) {
        if (q.isDark(r, c)) path += `M${c} ${r}h1v1h-1z`
      }
    }
    return `<svg width="200" height="200" viewBox="0 0 ${n} ${n}" shape-rendering="crispEdges">`
      + `<rect width="${n}" height="${n}" fill="#fff"/><path d="${path}" fill="#1B1B1C"/></svg>`
  } catch (e) {
    return `<div class="hint">二维码生成失败，请手输上面的配对码</div>`
  }
}

async function servePanel(port = 8787) {
  const http = await import('node:http')

  // 码会过期：10 分钟后失效。所以页面每次打开都看一眼，过期就换新的，
  // 并且「换一个配对码」按钮是真的换（以前那个按钮什么也没换）。
  const TTL = 10 * 60_000
  let code = ''
  let expires = 0
  let timer = null
  const token = randomBytes(16).toString('hex')   // 面板改状态用的本次启动随机令牌

  function refresh() {
    if (code && Date.now() < expires) return
    code = newCode()
    expires = Date.now() + TTL
    const mine = code   // 定时器闭包用这一次的码；以前读可变 code，换码后旧定时器会把新码提前作废
    publish(`arsnova-pair-${mine}`, pairString()).catch(() => {})
    if (timer) clearTimeout(timer)
    timer = setTimeout(() => {
      publish(`arsnova-pair-${mine}`, 'arsnova-pair-expired').catch(() => {})
    }, TTL)
    log(`配对码 ${code}（10 分钟内有效）`)
  }
  refresh()

  const renderPage = () => `<!doctype html><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>ArsNova Agens · 绑电脑</title>
<style>
 body{margin:0;background:#F4F3F1;color:#1B1B1C;font:15px/1.6 -apple-system,"Segoe UI",sans-serif}
 .wrap{max-width:560px;margin:0 auto;padding:56px 28px}
 .k{font:11px/1 ui-monospace,monospace;letter-spacing:.26em;color:#A9A9AD}
 h1{font-size:26px;margin:10px 0 6px;font-weight:600;letter-spacing:.02em}
 .rule{width:26px;height:2px;background:#C8551F;margin:22px 0}
 .code{font:64px/1 ui-monospace,monospace;letter-spacing:.12em;color:#C8551F;margin:22px 0 6px}
 .hint{color:#6E6E73;font-size:13px}
 .row{display:flex;justify-content:space-between;padding:12px 0;border-top:1px solid #E4E2DE}
 .v{font:13px/1.4 ui-monospace,monospace;color:#3A3A3C}
 button{margin-top:26px;border:1px solid #1B1B1C;background:#fff;padding:10px 18px;font-size:14px;cursor:pointer}
 button:hover{background:#1B1B1C;color:#fff}
</style>
<div class="wrap">
  <div class="k">ARSNOVA AGENS</div>
  <h1>让手机连上这台电脑</h1>
  <div class="rule"></div>
  <div class="hint">在手机 App 里：设置 → 电脑协同 → 输入配对码</div>
  <div class="code" id="code">${code}</div>
  <div class="hint">10 分钟内有效 · 也可以用相机扫下面的码</div>
  <div style="text-align:center;margin:22px 0">${qrSvg(`arsnova://pair?relay=${encodeURIComponent(RELAY)}&code=${code}`)}</div>
  <div style="margin-top:34px">
    <div class="row"><span class="hint">这台电脑</span><span class="v">${conf.name}</span></div>
    <div class="row"><span class="hint">可指挥的 Agent</span><span class="v">${(availableAgents().map(a => a.id).join('、') || '未发现')}</span></div>
    <div class="row"><span class="hint">中继</span><span class="v">${RELAY.replace(/^https?:\/\//, '')}</span></div>
    <div class="row"><span class="hint">开机自启</span><span class="v">双击 exe 旁的「安装自启.cmd」</span></div>
  </div>
  <button onclick="act('/new')">换一个配对码</button>
  <button onclick="act('/autostart')">生成开机自启脚本</button>
  <script>
    // 改状态只认 POST + 本次启动的随机令牌（别的网页读不到这个页面）
    function act(p){ fetch(p,{method:'POST',headers:{'X-ArsNova-Token':'${token}'}}).then(()=>location.reload()) }
  </script>
  <div style="margin-top:40px" class="k">这个网页关掉没关系；关掉那个黑色窗口才会停止服务</div>
</div>`

  let srv = http.createServer(async (req, res) => {
    // 本地面板只服务自己：Host 必须是回环地址（防 DNS rebinding —— 攻击者域名重绑定到
    // 127.0.0.1 时，浏览器送的 Host 仍是攻击者域名）；带 Origin 时也必须是回环。
    const actualPort = srv && srv.address() ? srv.address().port : port
    const host = String(req.headers.host || '')
    const origin = req.headers.origin
    const self1 = `127.0.0.1:${actualPort}`, self2 = `localhost:${actualPort}`
    const bad = (host !== self1 && host !== self2)
      || (origin && origin !== `http://${self1}` && origin !== `http://${self2}`)
    const plain = { 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff', 'Content-Type': 'text/plain; charset=utf-8' }
    if (bad) { res.writeHead(403, plain); res.end('forbidden'); return }
    let path = ''
    try { path = new URL(req.url, 'http://127.0.0.1').pathname } catch {}
    if (path === '/new' || path === '/autostart') {
      // 改状态只认 POST + 本次启动的随机令牌：<img src> 之类的 CSRF 拿不到令牌
      if (req.method !== 'POST' || req.headers['x-arsnova-token'] !== token) {
        res.writeHead(403, plain); res.end('forbidden'); return
      }
      if (path === '/new') {
        code = ''
        refresh()
        res.writeHead(200, { 'Cache-Control': 'no-store' }); res.end('ok')
        return
      }
      const dir = writeAutostartHelpers()
      res.writeHead(dir ? 200 : 500, { 'Cache-Control': 'no-store', 'Content-Type': 'text/plain; charset=utf-8' })
      res.end(dir || 'fail')
      return
    }
    if (req.method !== 'GET' && req.method !== 'HEAD') { res.writeHead(405, plain); res.end('method not allowed'); return }
    refresh()
    res.writeHead(200, { 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff', 'Content-Type': 'text/html; charset=utf-8' })
    res.end(renderPage())
  })
  srv = srv.listen(port, '127.0.0.1', () => {
    // port=0 时由系统分配，日志里要打实际端口（自检靠它拿地址）
    const actual = srv.address().port
    log(`面板：http://127.0.0.1:${actual}/  配对码 ${code}`)
  })

  try {
    const { exec } = await import('node:child_process')
    exec(`start "" http://127.0.0.1:${port}/`)
  } catch {}
  return code
}

// ---------------------------------------------------------------- 启动

/**
 * 配对码模式：把配对串发到 `arsnova-pair-<code>` 这个主题上，
 * 手机输 8 位码就能取到 —— 不用抄整串 base64，也不用建相机扫码。
 *
 * 安全性：码本身就是全部秘密，所以
 *   · 8 位 base32（32^8 ≈ 1e12，猜中概率可忽略）
 *   · 只在开始后 10 分钟内挂着
 *   · 一旦有设备成功配对（收到一条 ping），立刻撤下（ntfy 不能删消息，
 *     所以我们用"发一条作废标记"覆盖，取码时看到标记就拒绝）
 */
const CODE_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'

function newCode(n = 8) {
  const buf = randomBytes(n)
  let out = ''
  for (let i = 0; i < n; i++) out += CODE_ALPHABET[buf[i] % CODE_ALPHABET.length]
  return out
}

async function servePairingCode() {
  const code = newCode()
  const topic = `arsnova-pair-${code}`
  const payload = pairString()
  await publish(topic, payload)
  log(`配对码：${code}（10 分钟内有效，手机 App 里输这 8 位）`)
  setTimeout(async () => {
    try {
      await publish(topic, 'arsnova-pair-expired')
      log(`配对码 ${code} 已过期`)
    } catch {}
  }, 10 * 60_000)
}

if (argv.includes('--code')) {
  servePairingCode().catch((e) => console.error(e))
}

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
if (argv.includes('--print') || argv.includes('--code')) {
  // 显式参数模式：照旧在终端里干活
} else if (argv.length === 0 || argv.includes('--panel')) {
  // 双击 exe = 这里：开面板，把配对码放大给人看
  const pi = argv.indexOf('--port')
  const pn = pi >= 0 ? Number(argv[pi + 1]) : 8787
  const port = Number.isFinite(pn) ? pn : 8787   // 0 = 让系统分配
  servePanel(port).catch((e) => console.error('面板起不来：', e.message))
} else {
  servePairingCode().catch(() => {})
}

subscribe(UP, handle)
