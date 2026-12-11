# R8 保留规则：AndroidManifest 组件与 ML Kit AAR 自带规则会自动生效，此处仅补全缺失的构造器保留规则。
# firebase-components AAR 自带 `-keep class * implements ...ComponentRegistrar` 未保留无参构造器，R8 full mode 下会裁掉 <init>()。
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    <init>();
}
