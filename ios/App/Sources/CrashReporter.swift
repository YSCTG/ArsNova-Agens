import Foundation

/// 崩溃日志：把"为什么闪退"留在设备上。
///
/// 为什么需要：App 没上 App Store，也没有崩溃收集服务。真机上一点图标就退出时，
/// 用户手上没有任何信息。这里装两个钩子：
///   - `NSSetUncaughtExceptionHandler`：Objective-C 异常
///   - `signal`：SIGABRT / SIGSEGV 这类硬崩溃（Swift 的 fatalError 走这条）
/// 崩溃时写 `Documents/crash.log`，下次启动可以查看、导出。
///
/// 限制：只能抓"进程还在时"的崩溃；被系统直接 kill（内存、看门狗）抓不到。
///
/// 实现注意：C 函数指针**不能捕获上下文**，所以处理器必须是全局函数，
/// 不能写成 `signal(sig) { ... }` 这样的闭包（那样会捕获 sig）。
enum CrashReporter {

    static var logURL: URL {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("crash.log")
    }

    private static var installed = false

    static func install() {
        guard !installed else { return }
        installed = true
        NSSetUncaughtExceptionHandler(dshExceptionHandler)
        for sig in [SIGABRT, SIGSEGV, SIGILL, SIGBUS, SIGFPE, SIGTRAP] {
            signal(sig, dshSignalHandler)
        }
    }

    static func timestamp() -> String {
        let f = DateFormatter()
        f.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return f.string(from: Date())
    }

    static func write(_ text: String) {
        let body = text + "\n\n"
        if let handle = try? FileHandle(forWritingTo: logURL) {
            handle.seekToEndOfFile()
            handle.write(Data(body.utf8))
            try? handle.close()
        } else {
            try? Data(body.utf8).write(to: logURL)
        }
    }

    static func record(_ exception: NSException) {
        write("""
        [\(timestamp())] 未捕获异常
        name: \(exception.name.rawValue)
        reason: \(exception.reason ?? "-")
        调用栈:
        \(exception.callStackSymbols.joined(separator: "\n"))
        """)
    }

    static func record(signal signo: Int32) {
        write("""
        [\(timestamp())] 崩溃信号 \(signo)
        \(Thread.callStackSymbols.joined(separator: "\n"))
        """)
    }

    /// 上次崩溃的内容（没有就返回 nil）。
    static func last() -> String? {
        guard let data = try? Data(contentsOf: logURL),
              let text = String(data: data, encoding: .utf8),
              !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            return nil
        }
        return text
    }

    static func clear() {
        try? FileManager.default.removeItem(at: logURL)
    }

    /// 一句话摘要，给设置页显示。
    static func summary() -> String? {
        guard let text = last() else { return nil }
        let lines = text.split(separator: "\n").filter { !$0.trimmingCharacters(in: .whitespaces).isEmpty }
        guard let first = lines.first else { return text }
        return String(first) + "（共 \(lines.count) 行）"
    }
}

// MARK: - C 函数指针（不能捕获上下文）

private func dshExceptionHandler(_ exception: NSException) {
    CrashReporter.record(exception)
}

private func dshSignalHandler(_ signo: Int32) {
    CrashReporter.record(signal: signo)
    // 恢复默认处理，让系统照常终止（不要吞掉崩溃）
    signal(signo, SIG_DFL)
    raise(signo)
}
