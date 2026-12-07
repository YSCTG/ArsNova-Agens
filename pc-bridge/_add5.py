import io
p = r"arsnova-node.mjs"
s = io.open(p, encoding="utf-8").read()

a = '''function runShell(cmd, cwd, timeoutMs) {
  return new Promise((done) => {'''
b = '''function runShell(cmd, cwd, timeoutMs) {
  return new Promise((done) => {
    // Windows 上 cwd 不存在时，Node 报的是 "spawn cmd.exe ENOENT"，
    // 看起来像 shell 坏了。先自己检查，给人一句人话。
    try {
      if (cwd && !statSync(cwd).isDirectory()) {
        return done({ code: -1, out: `目录不存在：${cwd}` })
      }
    } catch {
      return done({ code: -1, out: `目录不存在：${cwd}` })
    }'''
assert a in s
s = s.replace(a, b, 1)

# 路径统一规整：手机传来的反斜杠可能被转义成双份
a2 = '''      if (req.op === 'list') {'''
b2 = '''      if (req.op === 'list') {'''
s = s.replace(a2, b2, 1)

# 统一 resolve 前先把重复的反斜杠压掉
a3 = '''function handoffPath(cwd) { return join(cwd, HANDOFF_NAME) }'''
b3 = '''/** 手机那头传过来的路径可能带双反斜杠，先规整再 resolve。 */
function cleanPath(p) {
  if (!p) return p
  return String(p).replace(/\\\\\\\\/g, '\\\\')
}

function handoffPath(cwd) { return join(cwd, HANDOFF_NAME) }'''
assert a3 in s
s = s.replace(a3, b3, 1)

for old, new in [
  ("const r = await runShell(req.cmd, req.cwd ? resolve(req.cwd) : homedir(), req.timeoutMs)",
   "const r = await runShell(req.cmd, req.cwd ? resolve(cleanPath(req.cwd)) : homedir(), req.timeoutMs)"),
  ("const cwd = req.cwd ? resolve(req.cwd) : homedir()\n\n      // 任务接力",
   "const cwd = req.cwd ? resolve(cleanPath(req.cwd)) : homedir()\n\n      // 任务接力"),
  ("const p = req.path && req.path.trim() ? resolve(req.path) : homedir()",
   "const p = req.path && req.path.trim() ? resolve(cleanPath(req.path)) : homedir()"),
  ("const cwd = req.cwd ? resolve(req.cwd) : homedir()\n      const sub",
   "const cwd = req.cwd ? resolve(cleanPath(req.cwd)) : homedir()\n      const sub"),
  ("const cwd = req.cwd ? resolve(req.cwd) : homedir()\n      if (req.op === 'read')",
   "const cwd = req.cwd ? resolve(cleanPath(req.cwd)) : homedir()\n      if (req.op === 'read')"),
]:
  if old in s:
    s = s.replace(old, new, 1)
io.open(p, "w", encoding="utf-8", newline="\n").write(s)
print("路径检查与规整已加")
