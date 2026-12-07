import io
p = r"arsnova-node.mjs"
s = io.open(p, encoding="utf-8").read()
a = "import { spawn } from 'node:child_process'"
b = '''import { spawn } from 'node:child_process'
import dns from 'node:dns'

// 有些网络解析出 IPv6 但走不通，Node 会先试 IPv6 然后整体超时
// （表现为 "fetch failed"，而 curl/PowerShell 却是好的）。强制 IPv4 优先。
dns.setDefaultResultOrder('ipv4first')'''
assert a in s
s = s.replace(a, b, 1)
io.open(p, "w", encoding="utf-8", newline="\n").write(s)
print("ipv4first 已加")
