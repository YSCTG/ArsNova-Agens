import io
p = r"arsnova-node.mjs"
s = io.open(p, encoding="utf-8").read()

# ---- 2) handle 里加：async 任务、task 查询、handoff、agents ----
a = '''    if (type === 'agent') {
      const name = req.agent || 'claude'
      if (!AGENTS[name]) return reply(false, `不认识的 agent：${name}（可用：${Object.keys(AGENTS).join(', ')}）`)
      const r = await runAgent(name, req.prompt || '', req.cwd ? resolve(req.cwd) : homedir())
      return reply(r.code === 0, r.out || '(无输出)', { code: r.code })
    }'''
b = '''    if (type === 'agents') {
      const list = availableAgents()
      return reply(true, list.map((a) => `${a.id}\\t${a.label}\\t${a.path}`).join('\\n') || '(一个都没找到)')
    }

    if (type === 'agent' || type === 'agent_async') {
      const name = req.agent || 'claude'
      if (!AGENTS[name]) return reply(false, `不认识的 agent：${name}（可用：${Object.keys(AGENTS).join(', ')}）`)
      const cwd = req.cwd ? resolve(req.cwd) : homedir()

      // 任务接力：把上一轮留下的 HANDOFF.md 拼在提示词前面，
      // 接谁的活、做到哪、下一步是什么，Agent 一眼看到。
      let prompt = req.prompt || ''
      if (req.handoff !== false) {
        const h = readHandoff(cwd)
        if (h.trim()) prompt = `【接手说明 HANDOFF.md】\\n${h}\\n\\n【这次的任务】\\n${prompt}`
      }

      // 异步形态：立刻返回 id，任务在后台跑，手机用 pc_task 回来问
      if (type === 'agent_async' || req.wait === 0) {
        const tid = req.id
        background(tid, 'agent:' + name, () => runAgent(name, prompt, cwd))
        return reply(true, `已派给 ${AGENTS[name].label}（任务 ${tid}）\\n它跑完用 pc_task 查结果。`, { taskId: tid })
      }

      const r = await runAgent(name, prompt, cwd)
      return reply(r.code === 0, r.out || '(无输出)', { code: r.code })
    }

    if (type === 'task') {
      const t = loadTask(req.taskId)
      if (!t) return reply(false, `没有这个任务：${req.taskId}`)
      const body = t.out || '(还没有输出)'
      return reply(true, `任务 ${t.id}\\n状态：${t.status}${t.code !== null ? ' · 退出码 ' + t.code : ''}` +
        `\\n用时：${t.endedAt ? Math.round((t.endedAt - t.startedAt) / 1000) + 's' : Math.round((Date.now() - t.startedAt) / 1000) + 's（还在跑）'}` +
        `\\n────\\n${body}`, { status: t.status, taskDone: t.status !== 'running' })
    }

    if (type === 'handoff') {
      const cwd = req.cwd ? resolve(req.cwd) : homedir()
      if (req.op === 'read') {
        const h = readHandoff(cwd)
        return reply(true, h || `（${cwd} 里没有 ${HANDOFF_NAME}）`)
      }
      const body = writeHandoff(cwd, req.content || '')
      return reply(true, `已写入 ${handoffPath(cwd)}\\n────\\n${body}`)
    }'''
assert a in s, "agent 分支锚点"
s = s.replace(a, b, 1)
io.open(p, "w", encoding="utf-8", newline="\n").write(s)
print("handle 已扩，括号差", s.count("{")-s.count("}"))
