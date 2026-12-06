package com.arsnova.agens;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 能力包：基础交互（核心包，不可关闭）。
 *
 * 这三个工具是"agent 与用户对话"的最小集合：
 * 提问、待办清单、系统通知。它们必须永远可用——所以 core=true。
 */
public final class PkgCore {

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("core", "基础交互");
        p.version = "1.1";
        p.core = true;
        p.tools.add(new Ask());
        p.tools.add(new TodoTool());
        p.tools.add(new Notify());
        Kernel.register(p);
    }

    static final class Ask extends Kernel.PkgTool {
        public String name() { return "ask_user"; }
        public String capability() { return "ui.inspect"; }
        public String description() {
            return "让用户在若干选项里挑一个（或几个）。选项要短，别把整段话塞进去。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"title", "options", "multi"}, new String[]{"string", "array", "boolean"},
                    new String[]{"问题", "选项数组", "是否多选"}),
                    new String[]{"title", "options"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            JSONArray opts = a.optJSONArray("options");
            if (opts == null || opts.length() == 0) return "错误：options 不能为空";
            String[] arr = new String[opts.length()];
            for (int i = 0; i < opts.length(); i++) arr[i] = opts.optString(i, "");
            String pick = ctx.askChoice(a.optString("title", "请选择"), arr, a.optBoolean("multi", false));
            return pick == null || pick.isEmpty() ? "用户没有选择。" : ("用户选择：" + pick);
        }
    }

    static final class TodoTool extends Kernel.PkgTool {
        public String name() { return "todo"; }
        public String capability() { return "fs.read"; }
        public String description() {
            return "维护当前会话的待办清单：不给 items 就显示，给 items 就整份替换，clear=true 清空。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"items", "clear"}, new String[]{"array", "boolean"},
                    new String[]{"[{text, status:pending|doing|done}]", "清空清单"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String sid = ctx.sessionId();
            if (a.optBoolean("clear", false)) {
                Todo.clear(ctx.app(), sid);
                ctx.onTodo("");
                return "清单已清空。";
            }
            JSONArray items = a.optJSONArray("items");
            if (items == null) return "当前清单：\n" + Todo.render(ctx.app(), sid);

            List<Todo.Item> list = new ArrayList<>();
            for (int i = 0; i < items.length(); i++) {
                JSONObject o = items.optJSONObject(i);
                if (o == null) continue;
                String st = o.optString("status", "pending");
                if (!"done".equals(st) && !"doing".equals(st)) st = "pending";
                list.add(new Todo.Item(o.optString("text", ""), st));
            }
            Todo.save(ctx.app(), sid, list);
            int done = 0;
            for (Todo.Item it : list) if ("done".equals(it.status)) done++;
            ctx.onTool("todo", done + "/" + list.size());
            ctx.onTodo(Todo.summary(ctx.app(), sid));
            return "清单已更新（" + done + "/" + list.size() + " 完成）：\n" + Todo.render(ctx.app(), sid);
        }
    }

    static final class Notify extends Kernel.PkgTool {
        public String name() { return "notify"; }
        public String capability() { return "notify"; }
        public String description() { return "发一条系统通知（任务跑完时叫醒用户）。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"title", "body"}, new String[]{"string", "string"},
                    new String[]{"通知标题", "通知正文"}),
                    new String[]{"title"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String title = a.optString("title", "ArsNova Agens");
            String body = a.optString("body", "");
            if (!ctx.gate("notify", title)) return ctx.denied("notify");
            try {
                NotificationManager nm = (NotificationManager)
                        ctx.app().getSystemService(android.content.Context.NOTIFICATION_SERVICE);
                if (nm == null) return "错误：没有通知服务";
                String ch = "dshnative";
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    nm.createNotificationChannel(new NotificationChannel(
                            ch, "ArsNova Agens", NotificationManager.IMPORTANCE_DEFAULT));
                }
                Notification.Builder b = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                        ? new Notification.Builder(ctx.app(), ch)
                        : new Notification.Builder(ctx.app());
                b.setContentTitle(title).setContentText(body)
                        .setSmallIcon(android.R.drawable.stat_notify_chat).setAutoCancel(true);
                nm.notify((int) (System.currentTimeMillis() % 100000), b.build());
                boolean enabled = nm.areNotificationsEnabled();
                return enabled ? "已发出通知：" + title
                        : "通知已发出，但系统里本应用的通知是关着的（可能看不到）。";
            } catch (Exception e) {
                return "错误：" + e.getMessage();
            }
        }
    }
}
