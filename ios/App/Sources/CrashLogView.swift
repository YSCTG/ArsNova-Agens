import SwiftUI

/// 崩溃日志查看页（`-crashlog` 启动，或从设置进入）。
struct CrashLogView: View {
    @State private var text: String?
    @State private var confirmClear = false
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Group {
                if let text {
                    ScrollView {
                        Text(text)
                            .font(.system(.caption, design: .monospaced))
                            .textSelection(.enabled)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(14)
                    }
                } else {
                    VStack(spacing: 10) {
                        Image(systemName: "checkmark.seal")
                            .font(.largeTitle)
                            .foregroundStyle(.green)
                        Text("没有崩溃记录")
                            .foregroundStyle(.secondary)
                        Text("（装到真机上如果闪退，下次打开这里会有日志）")
                            .font(.footnote)
                            .foregroundStyle(.tertiary)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            }
            .navigationTitle("崩溃日志")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
                if text != nil {
                    ToolbarItem(placement: .navigationBarTrailing) {
                        Button("清空") { confirmClear = true }
                    }
                }
            }
            .confirmationDialog("清空后无法恢复", isPresented: $confirmClear, titleVisibility: .visible) {
                Button("清空", role: .destructive) {
                    CrashReporter.clear()
                    text = nil
                }
                Button("取消", role: .cancel) {}
            }
            .onAppear { text = CrashReporter.last() }
        }
    }
}
