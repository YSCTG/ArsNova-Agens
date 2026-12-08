import io
p = r"arsnova-node.mjs"
lines = io.open(p, encoding="utf-8").read().split("\n")
out = []
for i, l in enumerate(lines):
    out.append(l)
    if 'class="code" id="code"' in l and i + 1 < len(lines) and "10 分钟内有效" in lines[i+1]:
        out.append('  <div class="hint">10 分钟内有效 · 也可以用相机扫下面的码</div>')
        out.append('  <div style="text-align:center;margin:22px 0">${qrSvg(`arsnova://pair?relay=${encodeURIComponent(RELAY)}&code=${code}`)}</div>')
        # 跳过原来的 hint 行
        lines[i+1] = "__SKIP__"
s = "\n".join([l for l in out if l != "__SKIP__"])

# 插入 qrSvg 助手
a = "async function servePanel(port = 8787) {"
b = '''/** 把一个短链接画成二维码（内联 SVG，不依赖外部服务）。 */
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

async function servePanel(port = 8787) {'''
assert a in s
s = s.replace(a, b, 1)

# import
if "import qrcode from 'qrcode-generator'" not in s:
    s = s.replace("import dns from 'node:dns'", "import dns from 'node:dns'\nimport qrcode from 'qrcode-generator'", 1)
io.open(p, "w", encoding="utf-8", newline="\n").write(s)
print("二维码已接入")
