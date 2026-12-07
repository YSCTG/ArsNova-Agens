import io
p = r"arsnova-node.mjs"
s = io.open(p, encoding="utf-8").read()

# ---- 1) 任务队列（内存 + 落盘，重启不丢） ----
anchor = "// ---------------------------------------------------------------- 命令白名单"
add = '''// ---------------------------------------------------------------- 任务队列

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
    : `# HANDOFF\\n\\n## 目标\\n${content}\\n\\n## 已完成\\n\\n## 下一步\\n\\n## 已知坑\\n\\n## 谁在跑\\n（手机 · ${new Date().toISOString()}）\\n`
  writeFileSync(handoffPath(cwd), body, 'utf8')
  return body
}

''' + anchor
assert anchor in s
s = s.replace(anchor, add, 1)
io.open(p, "w", encoding="utf-8", newline="\n").write(s)
print("任务队列 + HANDOFF 已加")
