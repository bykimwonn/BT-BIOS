# BT BIOS release shrinking rules.

# Kotlin serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.btsoftware.bios.**$$serializer { *; }
-keepclassmembers class com.btsoftware.bios.** { *** Companion; }
-keepclasseswithmembers class com.btsoftware.bios.** { kotlinx.serialization.KSerializer serializer(...); }

# Room
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-dontwarn androidx.room.paging.**

# SQLCipher
-keep class net.zetetic.database.** { *; }
-keep class net.sqlcipher.** { *; }
-dontwarn net.zetetic.database.**
-dontwarn net.sqlcipher.**

# Shizuku / Sui
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keep class rikka.sui.** { *; }
-dontwarn rikka.shizuku.**
-dontwarn moe.shizuku.**

# Keep native methods used by SQLCipher/LiteRT
-keepclasseswithmembernames class * { native <methods>; }

# Keep model metadata serializers and rule models
-keep class com.btsoftware.bios.core.rules.** { *; }
-keep class com.btsoftware.bios.core.ledger.** { *; }
-keep class com.btsoftware.bios.core.ai.** { *; }
