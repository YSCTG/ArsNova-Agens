# 示例界面插件（源码）

`android/assets/uiplug-sample/classes.dex` 由这里的 `SampleUiPlugin.java` 编译产出，
`plugin.json` 里的 `class` 必须与类名一致。

重新生成：

```powershell
# 1) 编译（classpath 里要有 android.jar 和 App 的 classes 目录）
javac -encoding UTF-8 -source 8 -target 8 ^
  -classpath "<android.jar>;build\apk\classes" ^
  -d build\uiplug-sample-out android\uiplug-sample-src\com\example\uiplug\SampleUiPlugin.java

# 2) 转 dex（classpath 传宿主 classes，避免把 UiPlugin 打进插件包）
set JAVA_HOME=<jdk>
<build-tools>\d8.bat --lib <android.jar> --min-api 26 ^
  --classpath build\apk\classes ^
  --output build\uiplug-sample-dex build\uiplug-sample-out\com\example\uiplug\SampleUiPlugin.class

# 3) 覆盖资源
copy build\uiplug-sample-dex\classes.dex android\assets\uiplug-sample\classes.dex
```

注意：示例曾经是**旧包名**（`com.dshnative.UiPlugin`）编译的，改名后一直加载失败——
`zip inst` 自检暴露的就是这个。改动接口后必须重新生成一次。
