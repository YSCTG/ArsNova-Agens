package com.arsnova.agens;

/**
 * 技能服务。
 *
 * 技能就是"一段可加载的说明"：目录 + 正文。它以前直接由 PkgAgent 里的 `skill` 工具
 * 从磁盘读，现在单独成包——关掉它，技能列表和正文都取不到，其余能力不受影响。
 */
public interface Skills {

    /** 技能目录（列出 id 与一句话说明）。 */
    String catalog();

    /** 取某个技能的正文；没有这个技能返回 null。 */
    String body(String id);
}
