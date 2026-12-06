package com.arsnova.agens;

/**
 * 隔离进程里的界面插件契约。
 *
 * 和 `UiPlugin` 的差别只有一处：返回的是**页面描述**（JSON），不是 View。
 * 好处是插件跑在 `:plugin` 进程里，崩了、乱来都伤不到主进程；
 * 代价是它只能用宿主提供的组件，不能自己 new 控件。
 *
 * 两种契约并存：
 *   UiPlugin      同进程、任意原生 View、完全信任
 *   RemotePlugin  独立进程、描述式界面、可隔离
 */
public interface RemotePlugin {

    int api();

    String id();

    String title();

    /**
     * 返回页面描述：
     * {"components":[{"type":"heading","text":"…"},{"type":"text","text":"…"}]}
     *
     * @param workspace 工作区绝对路径（只读用途）
     */
    String page(String workspace);
}
