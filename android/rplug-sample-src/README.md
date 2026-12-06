# 隔离进程示例插件（源码）

`android/assets/rplug-sample/classes.dex` 由这里编译产出。
**它以前是用旧包名 `com.dshnative.RemotePlugin` 编的**，改名后加载失败
（pdftest 里的 `rplug -> FAIL: ClassNotFoundException`）。

重新生成：

```powershell
javac -encoding UTF-8 -source 8 -target 8 ^
  -classpath "<android.jar>;build\apk\classes" ^
  -d build\rplug-out android\rplug-sample-src\com\example\rplug\SampleRemotePlugin.java

set JAVA_HOME=<jdk>
<build-tools>\d8.bat --lib <android.jar> --min-api 26 ^
  --classpath build\apk\classes ^
  --output build\rplug-dex build\rplug-out\com\example\rplug\SampleRemotePlugin.class

copy build\rplug-dex\classes.dex android\assets\rplug-sample\classes.dex
```
