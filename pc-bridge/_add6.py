import io
p = r"arsnova-node.mjs"
s = io.open(p, encoding="utf-8").read()
s = s.replace("for (let i = 0; i < 3; i++) {", "for (let i = 0; i < 5; i++) {", 1)
s = s.replace("      if (r.status === 429) await sleep(3000 * (i + 1))\n      else if (r.status < 500) throw lastErr          // 4xx 重试也没用",
              "      if (r.status === 429) await sleep(3000 * (i + 1))\n      else if (r.status < 500) throw lastErr          // 4xx 重试也没用", 1)
s = s.replace("    await sleep(500 * (i + 1))", "    await sleep(800 * Math.pow(2, i))   // 0.8s, 1.6s, 3.2s, 6.4s", 1)
io.open(p, "w", encoding="utf-8", newline="\n").write(s)
print("重试 5 次、指数退避")
