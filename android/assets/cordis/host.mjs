// Cordis 容器：在手机上加载一个 DSH 插件，并记录它想要什么。
//
// 用法：node host.mjs <插件目录或入口文件> [--probe]
//
// 为什么是"探针"而不是"完整兼容"：DSH 的服务 API 面没有公开文档，
// 与其猜，不如用 Proxy 把插件访问过的每个服务名都记下来，形成一份清单。
// 输出一律是 JSON 行，宿主按行解析。

import { Context } from './lib/index.js'
import { pathToFileURL } from 'node:url'
import { statSync, readFileSync, existsSync } from 'node:fs'
import { join, resolve, dirname } from 'node:path'

const target = process.argv[2] || '.'
const report = {
  ok: false,
  entry: null,
  accesses: [],      // 插件访问过的 ctx 属性（去重）
  stubbed: [],       // 我们兜底成空实现的属性
  registered: [],    // 插件注册出来的东西（工具/命令/事件）
  events: [],        // ctx.on 的事件名
  errors: [],
  logs: [],
}

const seen = new Set()
function note(kind, value) {
  const key = kind + ':' + value
  if (seen.has(key)) return
  seen.add(key)
  if (kind === 'access') report.accesses.push(value)
  else if (kind === 'stub') report.stubbed.push(value)
  else if (kind === 'event') report.events.push(value)
}

/** 一个"什么都接受、都记账"的通用桩：方法调用返回它自己，字段取用返回它自己。 */
function stub(name) {
  const fn = function () { return proxy }
  const proxy = new Proxy(fn, {
    get(_, prop) {
      if (prop === Symbol.toPrimitive || prop === 'toString' || prop === 'then') return () => ''
      if (typeof prop === 'symbol') return undefined
      note('stub', name + '.' + String(prop))
      return stub(name + '.' + String(prop))
    },
    apply() { return proxy },
    construct() { return proxy },
  })
  return proxy
}

// —— 真容器：Cordis 的 Context 负责服务、事件与生命周期 ——
const ctx = new Context()

// 宿主侧"已知的"服务：按 DSH 生态的习惯先给几个常见的，
// 认不出的走通用桩并记账（那份账就是兼容性清单）。
// Cordis 的 ctx.logger 既能当函数用（ctx.logger('name')），也能直接取字段（ctx.logger.info）。
// 所以这是一个"可调用的对象"：函数本身挂上 info/warn/error。
function makeLogger(defaultName) {
  const log = (level, name) => (...a) => {
    report.logs.push([level, (name ? name + ': ' : '') + a.map(String).join(' ')])
  }
  const factory = (name) => {
    const n = name || defaultName
    return { info: log('info', n), warn: log('warn', n), error: log('error', n), debug: () => {} }
  }
  factory.info = log('info', defaultName)
  factory.warn = log('warn', defaultName)
  factory.error = log('error', defaultName)
  factory.debug = () => {}
  return factory
}

const known = {
  logger: makeLogger('plugin'),
  config: () => ({}),
}

// 注册出来、真正可调用的 handler（--call 模式用它）
const toolHandlers = new Map()

// 工具注册的两种常见形状都兜住，注册到哪个都算"认识"
const toolsShim = {
  register(def) {
    const d = def || {}
    const name = d.name || d.id || ''
    const handler = d.handler || d.execute || d.run
    if (name && typeof handler === 'function') toolHandlers.set(name, handler)
    report.registered.push({
      kind: 'tool',
      name,
      description: d.description || '',
      schema: d.schema || d.parameters || null,
      hasSchema: !!(d.schema || d.parameters),
      hasHandler: typeof handler === 'function',
    })
    return () => {}
  },
  define(def) { return toolsShim.register(def) },
}

const commandsShim = {
  register(def) {
    const d = def || {}
    report.registered.push({ kind: 'command', name: d.name || d.command || '', description: d.description || '' })
    return () => {}
  },
  add(def) { return commandsShim.register(def) },
}

const wrapped = new Proxy(ctx, {
  get(t, prop) {
    if (typeof prop === 'symbol') return t[prop]
    const name = String(prop)
    note('access', name)
    if (name === 'tools') return toolsShim
    if (name === 'commands') return commandsShim
    if (name === 'logger' || name === 'log') return known.logger   // 是函数本身，别调用
    if (name === 'config') return known.config()
    // ctx.on / ctx.emit 之类是真的，交给 Cordis
    const v = t[prop]
    if (typeof v === 'function') {
      return (...args) => {
        if (name === 'on' && typeof args[0] === 'string') note('event', args[0])
        return v.apply(t, args)
      }
    }
    if (v !== undefined) return v
    return stub(name)
  },
})

// —— 找入口 ——
function findEntry(dir) {
  const candidates = ['index.mjs', 'index.js', 'index.ts', 'index.mts', 'main.mjs', 'main.js', 'main.ts', 'lib/index.mjs', 'lib/index.js', 'lib/index.ts']
  for (const c of candidates) {
    const p = join(dir, c)
    try { if (statSync(p).isFile()) return p } catch {}
  }
  try {
    const pkg = JSON.parse(String(readFileSync(join(dir, 'package.json'), 'utf8')))
    if (pkg.module) return join(dir, pkg.module)
    if (pkg.main) return join(dir, pkg.main)
  } catch {}
  return null
}

function emit(obj) {
  process.stdout.write(JSON.stringify(obj) + '\n')
}

// —— 模式分发 ——
const mode = target === '--call' ? 'call' : (target === '--list' ? 'list' : 'probe')
const callDir = process.argv[3] || '.'
const callName = process.argv[4] || ''
const callArgs = process.argv[5] || '{}'

/**
 * 把一个插件"跑起来"。
 *
 * 三种真实形状：
 *   1. export function apply(ctx, config)  —— 最常见
 *   2. export default class XxxService extends Service —— 必须 new（不能当函数调）
 *   3. export default (ctx) => {}          —— 函数式插件
 * 之前只认 1 和 3，遇到 Service 子类就报
 * "Class constructor ... cannot be invoked without 'new'"。
 */
function isClassLike(fn) {
  try {
    return /^\s*class[\s{]/.test(Function.prototype.toString.call(fn))
  } catch { return false }
}

async function runPlugin(plugin, ctx, config = {}) {
  // 顺序很重要：函数（含 class）先判。
  // 因为 Function.prototype.apply 对任何函数都存在，先判 .apply 会把 class 也当插件方法调，
  // 报 "Class constructor cannot be invoked without 'new'"。
  if (typeof plugin === 'function') {
    if (isClassLike(plugin)) return new plugin(ctx, config)
    return plugin(ctx, config)
  }
  if (plugin && typeof plugin.apply === 'function') {
    return plugin.apply.bind(plugin)(ctx, config)
  }
  throw new Error('插件没有导出函数、class 或 apply()')
}

/** 插件配置：插件目录下的 config.json，作为 apply(ctx, config) 的第二个参数。 */
function readConfig(dir) {
  try {
    const root = statSync(dir).isFile() ? dirname(dir) : dir
    const f = join(root, 'config.json')
    if (existsSync(f)) return JSON.parse(String(readFileSync(f, 'utf8')))
  } catch (e) {
    report.errors.push('config.json 读不了：' + e.message)
  }
  return {}
}

async function loadPlugin(dir) {
  const entry = statSync(dir).isFile() ? dir : findEntry(dir)
  if (!entry) throw new Error('没找到插件入口')
  const mod = await import(pathToFileURL(entry).href)
  const plugin = mod.default || mod
  await runPlugin(plugin, wrapped, readConfig(dir))
  return entry
}

if (mode === 'list' || mode === 'call') {
  try {
    report.entry = await loadPlugin(resolve(callDir))
    report.ok = true
    if (mode === 'call') {
      const h = toolHandlers.get(callName)
      if (!h) {
        report.errors.push('插件没有注册叫 ' + callName + ' 的工具')
      } else {
        const out = await h(JSON.parse(callArgs))
        report.result = out === undefined ? null : out
        report.called = callName
      }
    }
  } catch (e) {
    report.errors.push(String(e && e.message ? e.message : e))
  }
  emit({ type: 'report', ...report })
  process.exit(0)
}

try {
  const dir = resolve(target)
  let entry = null
  try {
    entry = statSync(dir).isFile() ? dir : findEntry(dir)
  } catch (e) {
    report.errors.push('找不到路径：' + dir)
  }
  if (!entry) {
    report.errors.push('没找到插件入口（index.mjs / main.js / package.json 的 module|main）')
  } else {
    report.entry = entry
    const mod = await import(pathToFileURL(entry).href)
    const plugin = mod.default || mod
    await runPlugin(plugin, wrapped, readConfig(dir))
    report.ok = true
  }
} catch (e) {
  report.errors.push(String(e && e.stack ? e.stack.split('\n').slice(0, 3).join(' | ') : e))
}

emit({ type: 'report', ...report })
// 探针跑完就走，不常驻
process.exit(0)
