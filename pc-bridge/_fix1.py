import io
p = r"arsnova-node.mjs"
s = io.open(p, encoding="utf-8").read()

# 1) 去重：同一个消息 id 只处理一次（长轮询窗口重叠会重复投递）
a = '''async function subscribe(topic, onMessage) {
  let since = Math.floor(Date.now() / 1000) - 2'''
b = '''async function subscribe(topic, onMessage) {
  let since = Math.floor(Date.now() / 1000) - 2
  const seen = new Set()'''
assert a in s
s = s.replace(a, b, 1)

a2 = '''        if (msg.event !== 'message' || !msg.message) continue
        if (typeof msg.time === 'number') since = Math.max(since, msg.time)'''
b2 = '''        if (msg.event !== 'message' || !msg.message) continue
        // 长轮询的返回窗口会重叠：同一条消息可能被投递多次。
        // 没有这个去重，每条命令会被执行 N 遍。
        if (msg.id && seen.has(msg.id)) continue
        if (msg.id) {
          seen.add(msg.id)
          if (seen.size > 1000) seen.clear()
        }
        if (typeof msg.time === 'number') since = Math.max(since, msg.time)'''
assert a2 in s
s = s.replace(a2, b2, 1)

# 2) 起 Agent 时把 stdin 关掉，否则 Claude Code 会等 3 秒并打 warning
a3 = '''    const child = spawn(exe, args, { cwd, windowsHide: true })'''
b3 = '''    const child = spawn(exe, args, { cwd, windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] })'''
assert a3 in s
s = s.replace(a3, b3, 1)
io.open(p, "w", encoding="utf-8", newline="\n").write(s)
print("去重 + stdin 已修")
