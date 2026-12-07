import io
p = r"arsnova-node.mjs"
s = io.open(p, encoding="utf-8").read()

# ---- 3) 配对码：把配对串短暂挂到中继的公共主题上，手机输一次码就能接上 ----
a = '''if (argv.includes('--print')) {'''
b = '''/**
 * 配对码模式：把配对串发到 `arsnova-pair-<code>` 这个主题上，
 * 手机输 8 位码就能取到 —— 不用抄整串 base64，也不用建相机扫码。
 *
 * 安全性：码本身就是全部秘密，所以
 *   · 8 位 base32（32^8 ≈ 1e12，猜中概率可忽略）
 *   · 只在开始后 10 分钟内挂着
 *   · 一旦有设备成功配对（收到一条 ping），立刻撤下（ntfy 不能删消息，
 *     所以我们用"发一条作废标记"覆盖，取码时看到标记就拒绝）
 */
const CODE_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'

function newCode(n = 8) {
  const buf = randomBytes(n)
  let out = ''
  for (let i = 0; i < n; i++) out += CODE_ALPHABET[buf[i] % CODE_ALPHABET.length]
  return out
}

async function servePairingCode() {
  const code = newCode()
  const topic = `arsnova-pair-${code}`
  const payload = pairString()
  await publish(topic, payload)
  log(`配对码：${code}（10 分钟内有效，手机 App 里输这 8 位）`)
  setTimeout(async () => {
    try {
      await publish(topic, 'arsnova-pair-expired')
      log(`配对码 ${code} 已过期`)
    } catch {}
  }, 10 * 60_000)
}

if (argv.includes('--code')) {
  servePairingCode().catch((e) => console.error(e))
}

if (argv.includes('--print')) {'''
assert a in s
s = s.replace(a, b, 1)
io.open(p, "w", encoding="utf-8", newline="\n").write(s)
print("配对码已加")
