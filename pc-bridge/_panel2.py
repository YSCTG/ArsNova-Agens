import io
p = r"arsnova-node.mjs"
s = io.open(p, encoding="utf-8").read()

# 1) 不带参数时进面板模式（双击就是它）
a = '''if (argv.includes('--panel')) {
  servePanel().catch((e) => console.error('面板起不来：', e.message))
} else if (!argv.includes('--print')) {
  servePairingCode().catch(() => {})
}'''
b = '''if (argv.includes('--print') || argv.includes('--code')) {
  // 显式参数模式：照旧在终端里干活
} else if (argv.length === 0 || argv.includes('--panel')) {
  // 双击 exe = 这里：开面板，把配对码放大给人看
  servePanel().catch((e) => console.error('面板起不来：', e.message))
} else {
  servePairingCode().catch(() => {})
}'''
assert a in s
s = s.replace(a, b, 1)

# 2) 文案：黑窗口才是服务本体
s = s.replace('<div style="margin-top:40px" class="k">关掉这个窗口等于停止服务</div>',
              '<div style="margin-top:40px" class="k">这个网页关掉没关系；关掉那个黑色窗口才会停止服务</div>')
io.open(p, "w", encoding="utf-8", newline="\n").write(s)
print("默认进面板")
