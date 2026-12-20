// PC 侧 vdisplay helper 测试客户端：node vstest.mjs <port> <token> '<json cmd>' ...
import net from 'node:net'
import fs from 'node:fs'

const port = Number(process.argv[2] || 18765)
const token = process.argv[3]
const cmds = process.argv.slice(4).map((s) => JSON.parse(s))
const sock = net.connect(port, '127.0.0.1')
let buf = ''
let qi = 0
const vars = {}
let capN = 0

sock.setTimeout(30000, () => { console.log('TIMEOUT'); process.exit(2) })
sock.on('connect', () => next())
function next() {
  if (qi >= cmds.length) { sock.end(); return }
  const c = cmds[qi++]
  if (c.cmd === '__sleep') { setTimeout(next, c.ms || 1000); return }
  if (c.cmd === '__save' && c.file) { setTimeout(next, 0); return }
  const payload = Object.assign({ token }, c)
  sock.write(JSON.stringify(payload).replace(/"__displayId__"/g, String(vars.displayId == null ? -1 : vars.displayId)) + '\n')
}
sock.on('data', (d) => {
  buf += d
  let i
  while ((i = buf.indexOf('\n')) >= 0) {
    const line = buf.slice(0, i)
    buf = buf.slice(i + 1)
    let o
    try { o = JSON.parse(line) } catch { console.log('NONJSON', line.slice(0, 200)); continue }
    if (o.displayId != null) vars.displayId = o.displayId
    if (o.data && typeof o.data === 'string' && o.data.length > 100) {
      console.log('CAPTURE_DATA ' + JSON.stringify({ width: o.width, height: o.height, file: 'build/tmp/vs-capture.json' }))
      try {
        capN++
        const fn = 'build/tmp/vs-capture-' + capN + '.json'
        fs.writeFileSync(fn, JSON.stringify({ width: o.width, height: o.height, data: o.data }))
        console.log('SAVED ' + fn)
      } catch (e) {}
      o.data = '<base64 ' + o.data.length + ' chars>'
    }
    console.log(JSON.stringify(o).slice(0, 1600))
    next()
  }
})
sock.on('error', (e) => console.log('SOCKERR', e.message))