package com.arsnova.agens;

/**
 * 档案板版的环境准备页。
 *
 * 为什么单独一个类：横屏必须在**清单里**声明，否则 Activity 会先按竖屏创建窗口、
 * 再被 setRequestedOrientation 转过去——用户看到的就是「先竖一下再横过来」。
 * 这里用清单的 screenOrientation 一次性按横屏创建。
 *
 * 内容与逻辑全在 SetupActivity（它按 instanceof 判断走档案板分支）。
 */
public class DossierActivity extends SetupActivity {
}
