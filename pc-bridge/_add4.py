import io
p = r"arsnova-node.mjs"
s = io.open(p, encoding="utf-8").read()
# 正常启动时也发一个配对码，省得用户再开一个终端
a = '''console.log('  等手机连进来…（Ctrl+C 退出）')
console.log('')
'''
b = '''console.log('  等手机连进来…（Ctrl+C 退出）')
console.log('')
if (!argv.includes('--print')) {
  servePairingCode().catch(() => {})
}
'''
assert a in s
s = s.replace(a, b, 1)
io.open(p, "w", encoding="utf-8", newline="\n").write(s)
print("启动时自动发码")
