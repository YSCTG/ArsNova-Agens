package com.arsnova.agens;

/**
 * 模式 = 电脑版的 agent preset。
 *
 * 只剩两个：
 *   cordis（Agens Mode）  提示词为空 —— 全能的工作执行模式
 *   lab   （ArsNova Mode） 隔离的自我迭代模式：必要时自己寻找和开发插件
 *
 * 为什么删掉了标准模式：它和创造模式能力完全一样（都是全开），差别只在提示词。
 * 而创造模式那时的提示词其实是**一本 .anp 说明书**（963 字符）。删掉标准模式，
 * 等于让这本说明书变成每个请求的默认开销，还会一直把模型的注意力往"要不要写插件"上带。
 * 现在说明书搬进了按需技能（anp-plugin），执行者的提示词回到 0 字符：
 * 请求成本与原来的标准模式完全相同，需要写插件时读一次技能就行。
 *
 * 历史上删掉的还有：
 *   · 程序化工具调用（ptc）—— 只往提示词加一句"先说计划"，能力与标准完全一样；
 *     一个要开新会话才生效的开关，只换来一句提示词，不值。
 *   · 极简 —— 实际语义是"只读"，但拉起应用、装包、发通知都还开着，名不副实。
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

    /** 第一个是默认模式。 */
    public static final Mode[] ALL = {
            new Mode("cordis", "Agens Mode", "全能的工作执行模式", ""),

            new Mode("lab", "ArsNova Mode", "隔离的自我迭代模式",
                    "你处在 ArsNova Mode（隔离的自我迭代模式）：除了完成任务，你还要把**会重复的流程**固化成插件。\n"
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
                  + "怎么写：先读技能 anp-plugin（manifest 结构、能力白名单、五种实现都在里面），"
                  + "再在实验室目录（见下方）新建 <id>/manifest.json。\n"
                  + "scope 必须写 \"lab\"，这样它只在 ArsNova Mode 里出现，不会污染 Agens Mode；"
                  + "source 写清出处（移植的写仓库名，自己写的写 written），人提升时靠它判断该不该信。\n"
                  + "写完必须做两件事：①fs_read 回读 manifest 自查（tools 是对象数组、三项键齐全、"
                  + "capabilities 只写白名单里的）；②调用一次新工具，把它的结果和刚才手工做的结果对照，"
                  + "一致才算学会，不一致就改，改不好就删掉。\n"
                  + "不要为了写而写；实验室里躺着的每个工具都在占模型的上下文。"),
    };

    public static Mode byId(String id) {
        for (Mode m : ALL) if (m.id.equals(id)) return m;
        // 旧会话里可能存着已删除的模式（standard / ptc / minimal），一律回落到默认
        return ALL[0];
    }
}
