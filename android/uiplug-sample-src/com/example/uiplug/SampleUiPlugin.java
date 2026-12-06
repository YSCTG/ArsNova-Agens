package com.example.uiplug;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.arsnova.agens.UiPlugin;

import org.json.JSONObject;

/**
 * 示例界面插件：证明"原生 View 由插件自己 new"这条链路是通的。
 * 这份源码放在仓库里（build/uiplug-sample-src），classes.dex 由它编译产出。
 */
public class SampleUiPlugin implements UiPlugin {

    public int api() { return 1; }

    public String id() { return "com.example.uiplug"; }

    public String title() { return "示例插件"; }

    public String subtitle() { return "原生界面 · 不是网页"; }

    public View build(Context context, JSONObject props) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(48, 48, 48, 48);
        TextView t = new TextView(context);
        t.setText("这是一个原生 View，由插件自己 new 出来。\n工作区：" + props.optString("workspace", ""));
        t.setTextSize(18);
        t.setTextColor(0xFF1B1B1C);
        box.addView(t);
        return box;
    }
}
