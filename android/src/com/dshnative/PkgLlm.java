package com.dshnative;

import android.content.Context;

/**
 * 服务包：模型接入。
 *
 * 这个包没有工具，只有一个服务：`llm`。
 * 它证明"非工具能力也能是包"——以前 LLM 客户端是 Agent 里 new 出来的字段，
 * 换服务商要改 Agent；现在换实现类 + 换个包就行。
 */
final class PkgLlm {

    private PkgLlm() {}

    static Kernel.Pkg install(Context c, Llm impl) {
        Kernel.Pkg p = new Kernel.Pkg("llm", "模型接入");
        p.version = "1.0";
        p.kind = Kernel.Pkg.KIND_SERVICE;
        p.services.add(new Kernel.Service("llm", impl));
        Kernel.register(p);
        return p;
    }
}
