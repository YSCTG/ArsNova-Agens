import Foundation

/// 对齐安卓 41.x / 42.x 的三个能力：`plan_submit`、`plugin_inspect`、`jury` / `best_of`。
///
/// 为什么单独一个文件：安卓侧这些工具是零散加进去的，
/// iOS 这边一次写清楚，并且**都放在顶层**——上一次把 `Jury` 嵌在 enum 里，
/// CI 报了 "cannot find 'Jury' in scope"，回滚掉了。这次不重蹈。
public enum AlignTools {

    public static func all() -> [any Tool] {
        [PlanSubmit(), PluginInspect(), Jury(), BestOf()]
    }

    // MARK: - plan_submit（计划闸）

    /// 把计划交给用户确认，批准了才继续。
    ///
    /// 和 `plan_present` 的区别：那个只是"亮出来"，这个**会等用户回答**，
    /// 被拒就明确要求模型停下来问清楚。
    struct PlanSubmit: Tool {
        let name = "plan_submit"
        let description = "把计划交给用户确认。批准后才会继续；被拒就先问清要改什么。动多个文件或风险高时先用它对齐。"
        var parameters: JSONSchema {
            JSONSchema(properties: [
                .init("plan", "string", "分步骤的计划，越具体越好"),
            ], required: ["plan"])
        }

        func run(_ args: JSONValue, in ctx: ToolContext) async throws -> String {
            guard let plan = args["plan"]?.stringValue,
                  !plan.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                throw ToolError.badArgument("缺少 plan")
            }
            // 存一份，用户事后还能翻
            let url = ctx.workspace.appendingPathComponent("plan.md")
            try? Data(("# 执行计划\n\n" + plan + "\n").utf8).write(to: url)

            let question = "批准这个计划吗？\n\n" + plan + "\n\n（回复「批准」开始执行；或指出要改哪里）"
            let answer = await AskBroker.shared.ask(question)
            let trimmed = answer.trimmingCharacters(in: .whitespacesAndNewlines)
            ctx.audit("plan_submit", trimmed.isEmpty ? "(未回答)" : trimmed)

            if trimmed.isEmpty {
                return "用户没有回答。不要开始执行，先问清楚。"
            }
            let ok = trimmed.contains("批准") || trimmed.contains("同意")
                || trimmed.lowercased().contains("ok") || trimmed.lowercased().contains("yes")
            if ok {
                return "计划已批准。按计划执行；中途改主意就再交一份新计划。"
            }
            return "用户没有批准，反馈是：\(trimmed)\n按这条反馈修改计划，不要直接执行。"
        }
    }

    // MARK: - plugin_inspect（扩展自省）

    struct PluginInspect: Tool {
        let name = "plugin_inspect"
        let description = "自省：列出装了哪些插件、各自声明了什么。detail:true 会展开每条内容。"
        var parameters: JSONSchema {
            JSONSchema(properties: [
                .init("detail", "boolean", "是否展开细节"),
            ], required: [])
        }

        func run(_ args: JSONValue, in ctx: ToolContext) async throws -> String {
            let catalog = PluginHost.catalog(in: ctx.workspace, reserved: Set<String>())
            return catalog.isEmpty ? "没有装插件。" : catalog
        }
    }

    // MARK: - jury / best_of（多路取样）

    /// 让多个子 agent 各自独立回答，再合并成一份结论。
    ///
    /// 与安卓的差别：安卓能给每个子 agent 指定不同模型；iOS 的 runner 只接收 prompt，
    /// 所以这里是**同一个模型的多次独立取样**。独立上下文仍能暴露不同思路。
    struct Jury: Tool {
        let name = "jury"
        let description = "让多个子 agent 各自独立回答同一问题（独立上下文），再合并成一份结论并指出分歧。"
        var parameters: JSONSchema {
            JSONSchema(properties: [
                .init("task", "string", "要评审的问题/任务"),
                .init("members", "number", "几个独立回答，默认 3"),
            ], required: ["task"])
        }

        func run(_ args: JSONValue, in ctx: ToolContext) async throws -> String {
            guard let task = args["task"]?.stringValue, !task.isEmpty else {
                throw ToolError.badArgument("缺少 task")
            }
            guard let sub = ctx.sub else {
                throw ToolError.denied("当前上下文没有接子模型")
            }
            let n = min(5, max(2, args["members"]?.intValue ?? 3))
            ctx.audit("jury", task)

            var answers: [String] = []
            for i in 1...n {
                let ask = task + "\n\n（第 \(i) 份独立回答：请独立判断，不要假设别人怎么想。）"
                answers.append(await sub(ask))
            }
            var merge = "同一问题有 \(n) 份独立回答。请合并成一份更好的结论："
            merge += "保留各自正确之处，明确指出分歧，不要罗列来源。\n\n问题：\(task)\n\n"
            for (i, a) in answers.enumerated() {
                merge += "回答\(i + 1)：\n\(a)\n\n"
            }
            let merged = await sub(merge)

            var out = "各家结论：\n\n"
            for (i, a) in answers.enumerated() {
                out += "【第\(i + 1)份】\n\(a)\n\n"
            }
            return out + "合并后：\n" + merged
        }
    }

    struct BestOf: Tool {
        let name = "best_of"
        let description = "生成 N 个不同思路的完整版本，再挑出最好的一版作为最终结果。"
        var parameters: JSONSchema {
            JSONSchema(properties: [
                .init("task", "string", "任务描述"),
                .init("n", "number", "候选数 2–5，默认 3"),
            ], required: ["task"])
        }

        func run(_ args: JSONValue, in ctx: ToolContext) async throws -> String {
            guard let task = args["task"]?.stringValue, !task.isEmpty else {
                throw ToolError.badArgument("缺少 task")
            }
            guard let sub = ctx.sub else {
                throw ToolError.denied("当前上下文没有接子模型")
            }
            let n = min(5, max(2, args["n"]?.intValue ?? 3))
            ctx.audit("best_of", task)

            var cands = [String](repeating: "", count: n)
            await withTaskGroup(of: (Int, String).self) { group in
                for i in 0..<n {
                    group.addTask {
                        let variant = task + "\n\n（第 \(i + 1) 版：请用不同思路/结构给出完整结果，不要解释你在做第几版。）"
                        return (i, await sub(variant))
                    }
                }
                for await (i, text) in group {
                    cands[i] = text
                }
            }

            var ask = "同一任务有 \(n) 个版本，请挑出最好的一版并直接给出最终结果"
            ask += "（可以小幅融合，但不要输出评审过程）。\n\n任务：\(task)\n\n"
            for (i, c) in cands.enumerated() {
                ask += "版本\(i + 1)：\n\(c)\n\n"
            }
            let best = await sub(ask)
            return "从 \(n) 个候选里选出的最终结果：\n" + best
        }
    }
}
