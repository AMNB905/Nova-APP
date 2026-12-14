# Tinker 壳（TinkerApplication 子类）通过类名字符串加载代理 ApplicationLike，
# D8/R8 静态分析看不到这条引用，必须显式保留并钉进主 dex。
-keep class com.am.music.AMMusicApp { *; }
-keep class com.am.music.AMMusicAppLike { *; }
