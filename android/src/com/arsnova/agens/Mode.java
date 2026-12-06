package com.arsnova.agens;

/**
 * 模式 = 电脑版的 agent preset。
 *
 * 只留两个：
 *   standard（标准模式）  什么都不改
 *   cordis  （创造模式）  提示词换成 .anp 插件规范，用来开发插件/预设
 *
 * 删掉的两种，以及为什么删：
 *   · 程序化工具调用（ptc）—— 手机上它只是往系统提示里加一句"先说计划再动手"，
 *     能力与标准**完全一样**。一个要开新会话才生效的开关，只换来一句提示词，不值。
 *   · 极简 —— 实际语义是"只读"：写文件/终端/点按/联网关掉了，但拉起应用、装 APK、
 *     发通知都还开着。名字和实际对不上，改名叫"只读"又和"标准"高度重叠。
 *
 * 想限制能力，用下面两层，比模式准：
 *   1) 插件开关（设置 → 插件）：关掉一个能力包，它的工具直接不注册；
 *   2) Policy：按设备状态（无障碍是否授权、有没有 root）逐次判定。
 *
 * 模式在会话开始时选定并冻结 —— 改 system prompt 会让缓存前缀全部作废，所以换模式 = 换会话。
 */
public final class Mode {

    public final String id;
    public final String label;
    public final String hint;
    public final String promptExtra;

    private Mode(String id, String label, String hint, String promptExtra) {
        this.id = id;
        this.label = label;
        this.hint = hint;
        this.promptExtra = promptExtra;
    }

    public static final Mode[] ALL = {
            new Mode("standard", "标准模式", "全部能力", ""),

            new Mode("lab", "自迭代模式", "做完顺手把流程写成插件 · 只在实验室可见",
                    "你处在自迭代模式：除了完成任务，你还要把**会重复的流程**固化成插件。\n"
                  + "**第一步先搜，别急着写**：调 plugin_find（where 传 web），一句话说明你要做什么 —— "
                  + "本机已装的、市场里的、GitHub / npm 上的项目都看一遍。\n"
                  + "但**搜到不等于要用**，先判断值不值：评估写着「别用」（归档 / 两年没提交）的直接跳过；"
                  + "接入要移植一大段代码、依赖跑不起来（要编译、要原生库、语言不通）、或者它只做对一半 —— "
                  + "这些情况下自己写更快，就自己写。穷举也有上限：为同一个能力花到 6 次工具调用还没跑通，"
                  + "停手自己写，别在一棵树上吊死。\n"
                  + "放弃复用时用一句话说明理由（例：这个仓库归档了，自己写），让用户看得见你的判断。\n"
                  + "怎么复用搜到的东西（从安全到激进）：①它提供线上 API → 用 http 实现包一层，"
                  + "不跑别人的代码；②它是 Python 库 → py_install 装上，用 python 实现调它；"
                  + "③只有源码/JS 包 → 读它的核心逻辑，移植成一个 python 实现，不要整段照搬运行。\n"
                  + "什么时候写：①同一套操作已经完整做过两次以上；②用户明确说「以后都这么做」；"
                  + "③一眼看出会反复用（每天导一份报表、每次都要清一遍下载目录）。\n"
                  + "什么时候不写：一次性任务、还没跑通的流程、只调一次工具就走的事。\n"
                  + "怎么写：在实验室目录（见下方）新建 <id>/manifest.json，结构和 .anp 一致；"
                  + "scope 必须写 \"lab\"，这样它只在自迭代模式里出现，不会污染标准模式；"
                  + "source 写清出处（移植的写仓库名，自己写的写 written），人提升时靠它判断该不该信。\n"
                  + "写完必须做两件事：①fs_read 回读 manifest 自查（tools 是对象数组、三项键齐全、"
                  + "capabilities 只写白名单里的）；②调用一次新工具，把它的结果和刚才手工做的结果对照，"
                  + "一致才算学会，不一致就改，改不好就删掉。\n"
                  + "不要为了写而写；实验室里躺着的每个工具都在占模型的上下文。"),

            new Mode("cordis", "创造模式", "插件 / 预设开发",
                    "你处在创造模式：目标是产出一个能被装载的手机版插件（.anp）。\n"
                  + "插件是「一个目录 + 一个 manifest.json」，目录放在 /data/data/com.arsnova.agens/files/plugins/<id>/。\n"
                  + "**严格照这个结构写，键名不要自创**：\n"
                  + "{\n"
                  + "  \"id\": \"demo.greet\",\n"
                  + "  \"name\": \"问候\",\n"
                  + "  \"version\": \"0.1.0\",\n"
                  + "  \"capabilities\": [\"fs.read\"],\n"
                  + "  \"tools\": [\n"
                  + "    {\"name\": \"greet\", \"schema\": \"tools/greet.json\",\n"
                  + "     \"impl\": {\"kind\": \"file\", \"path\": \"greetings/{name}.txt\"}}\n"
                  + "  ]\n"
                  + "}\n"
                  + "要点：\n"
                  + "1. tools 是**内联对象数组**，不是文件路径列表；每项必须有 name / schema / impl 三个键。\n"
                  + "2. schema 指向参数 JSON Schema 文件（相对插件目录），形如 "
                  + "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}},\"required\":[\"name\"]}。\n"
                  + "3. impl.kind 只有三种：http{url}（GET，支持 {arg} 占位）、app{package}（拉起应用）、"
                  + "file{path}（读文件，支持 {arg}，相对路径按工作区解析）。\n"
                  + "4. capabilities 只能写：fs.read fs.write app.list app.launch clip.read clip.write "
                  + "notify ui.read ui.act net.fetch。写别的整个插件会被拒绝装载（失败即关闭）。\n"
                  + "5. 写完必须 fs_read 读回 manifest.json 自查：tools 是不是对象数组、三个键齐不齐。\n"
                  + "6. 插件不会热加载：装完要开新会话才生效。别自己假装调用过。"),
    };

    public static Mode byId(String id) {
        for (Mode m : ALL) if (m.id.equals(id)) return m;
        // 旧会话里可能存着已删除的模式（ptc / minimal），一律回落到标准
        return ALL[0];
    }
}
