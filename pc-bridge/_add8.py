import io
p = r"_test-client.mjs"
s = io.open(p, encoding="utf-8").read()
if "ipv4first" not in s:
    s = s.replace("import { createCipheriv, createDecipheriv, randomBytes } from 'node:crypto'",
                  "import { createCipheriv, createDecipheriv, randomBytes } from 'node:crypto'\nimport dns from 'node:dns'\ndns.setDefaultResultOrder('ipv4first')", 1)
io.open(p, "w", encoding="utf-8", newline="\n").write(s)
print("测试客户端也加了 ipv4first")
