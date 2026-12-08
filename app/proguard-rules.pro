# 一键照片精修 - 混淆保留规则
# 本项目 release 默认未开启混淆（isMinifyEnabled=false），此文件仅作占位与备用。

# 保留 ML Kit 模型相关的类，避免反射调用被混淆
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.** { *; }
