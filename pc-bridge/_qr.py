import io
p = r"arsnova-node.mjs"
s = io.open(p, encoding="utf-8").read()

# 1) 引入二维码库
a = "import dns from 'node:dns'"
b = "import dns from 'node:dns'\nimport qrcode from 'qrcode-generator'"
assert a in s
s = s.replace(a, b, 1)

# 2) 面板里画码：内容 = arsnova://pair?relay=…&code=XXXX（短、无 base64 陷阱）
a2 = '''    <div class="code" id="code">${code}</div>
    <div class="hint">10 分钟内有效</div>'''
b2 = '''    <div class="code" id="code">${code}</div>
    <div class="hint">10 分钟内有效 · 或用相机扫下面的码</div>
    <div style="text-align:center;margin:22px 0">${qrSvg(`arsnova://pair?relay=${encodeURIComponent(RELAY)}&code=${code}`)}</div>'''
assert a2 in s
s = s.replace(a2, b2, 1)

# 3) qrSvg 助手
a3 = "async function servePanel(port = 8787) {"
b3 = '''/** 把一个短链接画成二维码（内联 SVG，不依赖外部服务）。 */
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
    return `<svg width="200" height="200" viewBox="0 0 ${n} ${n}" shape-rendering="crispEdges">
      <rect width="${n}" height="${n}" fill="#fff"/><path d="${path}" fill="#1B1B1C"/></svg>`
  } catch (e) {
    return `<div class="hint">二维码生成失败（${e.message}），请手输上面的配对码</div>`
  }
}

async function servePanel(port = 8787) {'''
assert a3 in s
s = s.replace(a3, b3, 1)
io.open(p, "w", encoding="utf-8", newline="\n").write(s)
print("二维码已接入面板")
