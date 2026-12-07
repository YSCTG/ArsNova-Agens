import io
p = r"arsnova-node.mjs"
s = io.open(p, encoding="utf-8").read()
a = '''  const reply = (ok, text, extra = {}) => publish(DOWN, seal({ id, ok, text, ...extra }))'''
b = '''  // 中继单条消息有大小上限（ntfy 默认 4KB），太长就截断 ——
  // 宁可让手机看到"…(截断)"，也不要整条发不出去。
  const reply = (ok, text, extra = {}) => {
    let t = String(text ?? '')
    if (t.length > 2500) t = t.slice(0, 2500) + '\\n…(结果过长已截断)'
    return publish(DOWN, seal({ id, ok, text: t, ...extra }))
  }'''
assert a in s
s = s.replace(a, b, 1)
io.open(p, "w", encoding="utf-8", newline="\n").write(s)
print("截断已加")
