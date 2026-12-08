import io
p = r"arsnova-node.mjs"
s = io.open(p, encoding="utf-8").read()

# 1) 起一个本地页面：大字配对码 + 状态 + 说明
a = "// ---------------------------------------------------------------- 启动"
b = '''// ---------------------------------------------------------------- 本地面板

/**
 * 给"双击 exe"的用户看的面板。
 *
 * 终端对普通人就是黑魔法：一行行日志滚过去，配对码夹在中间。
 * 所以默认开一个本地网页，把配对码放大、把"下一步"写成一句话。
 */
async function servePanel(port = 8787) {
  const http = await import('node:http')
  const code = newCode()
  const topic = `arsnova-pair-${code}`
  publish(topic, pairString()).catch(() => {})
  setTimeout(() => { publish(topic, 'arsnova-pair-expired').catch(() => {}) }, 10 * 60_000)

  const page = `<!doctype html><meta charset="utf-8">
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
  <div class="hint">10 分钟内有效</div>
  <div style="margin-top:34px">
    <div class="row"><span class="hint">这台电脑</span><span class="v">${conf.name}</span></div>
    <div class="row"><span class="hint">可指挥的 Agent</span><span class="v">${(availableAgents().map(a => a.id).join('、') || '未发现')}</span></div>
    <div class="row"><span class="hint">中继</span><span class="v">${RELAY.replace(/^https?:\\/\\//, '')}</span></div>
  </div>
  <button onclick="fetch('/new').then(()=>location.reload())">换一个配对码</button>
  <div style="margin-top:40px" class="k">关掉这个窗口等于停止服务</div>
</div>`

  http.createServer(async (req, res) => {
    if (req.url === '/new') { res.writeHead(200); res.end('ok'); return }
    res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' })
    res.end(page)
  }).listen(port, '127.0.0.1')

  log(`面板：http://127.0.0.1:${port}/  配对码 ${code}`)
  try {
    const { exec } = await import('node:child_process')
    exec(`start "" http://127.0.0.1:${port}/`)
  } catch {}
  return code
}

''' + a
assert a in s
s = s.replace(a, b, 1)

# 2) 启动时按参数决定：--gui 开面板，否则照旧
a2 = '''if (!argv.includes('--print')) {
  servePairingCode().catch(() => {})
}'''
b2 = '''if (argv.includes('--panel')) {
  servePanel().catch((e) => console.error('面板起不来：', e.message))
} else if (!argv.includes('--print')) {
  servePairingCode().catch(() => {})
}'''
assert a2 in s
s = s.replace(a2, b2, 1)
io.open(p, "w", encoding="utf-8", newline="\n").write(s)
print("面板模式已加")
