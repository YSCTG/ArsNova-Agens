import Foundation

/// 五字段 cron 解析（分 时 日 月 周），对齐安卓版 `Cron.java`。
///
/// 桌面版的调度支持 cron / daily / weekly；iOS 这边原来只有 `after_seconds`，
/// 表达不了"工作日九点"。这里用纯 Swift 补上，不依赖任何系统库。
///
/// 支持：`*`、数字、`a-b`、`a-b/n`、`a,b,c`、`*/n`。
/// 不支持：秒字段、英文月名/星期名、`L`/`W`/`#` 扩展。
public struct CronSpec {

    private let minutes: [Int]
    private let hours: [Int]
    private let days: [Int]
    private let months: [Int]
    private let dows: [Int]        // 0 = 周日 … 6 = 周六

    public enum ParseError: Error, CustomStringConvertible {
        case badFieldCount(Int)
        case badValue(String)
        case outOfRange(String, String)

        public var description: String {
            switch self {
            case .badFieldCount(let n): return "cron 要 5 段（分 时 日 月 周），收到 \(n) 段"
            case .badValue(let s): return "看不懂这段 cron：\(s)"
            case .outOfRange(let label, let s): return "\(label) 的值越界：\(s)"
            }
        }
    }

    public init(_ expr: String) throws {
        let f = expr.split(separator: " ").map(String.init).filter { !$0.isEmpty }
        guard f.count == 5 else { throw ParseError.badFieldCount(f.count) }
        minutes = try CronSpec.field(f[0], 0, 59, "分")
        hours = try CronSpec.field(f[1], 0, 23, "时")
        days = try CronSpec.field(f[2], 1, 31, "日")
        months = try CronSpec.field(f[3], 1, 12, "月")
        dows = try CronSpec.field(f[4].replacingOccurrences(of: "7", with: "0"), 0, 6, "周")
    }

    private static func field(_ spec: String, _ lo: Int, _ hi: Int, _ label: String) throws -> [Int] {
        var hit = Set<Int>()
        for part in spec.split(separator: ",") {
            var p = String(part)
            var step = 1
            if let slash = p.firstIndex(of: "/") {
                guard let s = Int(p[p.index(after: slash)...]), s > 0 else {
                    throw ParseError.badValue(String(part))
                }
                step = s
                p = String(p[..<slash])
            }
            let a: Int, b: Int
            if p == "*" {
                a = lo; b = hi
            } else if let dash = p.firstIndex(of: "-") {
                guard let x = Int(p[..<dash]),
                      let y = Int(p[p.index(after: dash)...]) else {
                    throw ParseError.badValue(String(part))
                }
                a = x; b = y
            } else {
                guard let v = Int(p) else { throw ParseError.badValue(String(part)) }
                a = v
                b = step > 1 ? hi : v
            }
            guard a >= lo, b <= hi, a <= b else {
                throw ParseError.outOfRange(label, String(part))
            }
            var v = a
            while v <= b {
                hit.insert(v)
                v += step
            }
        }
        guard !hit.isEmpty else { throw ParseError.badValue(spec) }
        return hit.sorted()
    }

    /// 这一分钟该不该触发。日与周是"或"关系（和 cron 一致）。
    public func matches(_ date: Date, calendar: Calendar = .current) -> Bool {
        let c = calendar.dateComponents([.minute, .hour, .day, .month, .weekday], from: date)
        guard let mi = c.minute, let h = c.hour, let d = c.day,
              let mo = c.month, let wd = c.weekday else { return false }
        guard minutes.contains(mi), hours.contains(h), months.contains(mo) else { return false }
        let anyDay = days.count == 31
        let anyDow = dows.count == 7
        let dayOk = days.contains(d)
        let dowOk = dows.contains(wd - 1)
        if anyDay && anyDow { return true }
        if anyDay { return dowOk }
        if anyDow { return dayOk }
        return dayOk || dowOk
    }

    /// 下一次触发时间。最多往后找 366 天，找不到返回 nil。
    public func next(after date: Date = Date(), calendar: Calendar = .current) -> Date? {
        var t = calendar.date(bySetting: .second, value: 0, of: date) ?? date
        t = t.addingTimeInterval(60)          // 从下一分钟开始找
        for _ in 0..<(366 * 24 * 60) {
            if matches(t, calendar: calendar) { return t }
            t = t.addingTimeInterval(60)
        }
        return nil
    }
}
