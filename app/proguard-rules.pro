# kotlinx.serialization ships its own R8 rules; these keep our @Serializable models' companions
# for the explicit serializer() calls (catalog, façade analysis, home fixes).
-keepclassmembers @kotlinx.serialization.Serializable class com.twinkletrim.app.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class com.twinkletrim.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
# Keep line numbers for readable crash reports.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
