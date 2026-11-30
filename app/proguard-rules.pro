# Video's R8 rules. Libraries that ship consumer rules (Compose, Media3, Coil, DataStore, OkHttp,
# kotlinx-serialization) cover themselves; these cover what Video relies on.

-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-keepclassmembers @kotlinx.serialization.Serializable class com.iwankurnia.video.** {
    *** Companion;
    static <fields>;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class com.iwankurnia.video.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.iwankurnia.video.**$$serializer { *; }
-keepclassmembers enum com.iwankurnia.video.** { *; }

# BouncyCastle: JCA providers look algorithms up by class name at runtime (SFTP).
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**

# sshj and smbj build their ciphers, key exchanges, signatures and SMB messages by name/factory.
-keep class net.schmizz.** { *; }
-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }
-dontwarn net.engio.mbassy.**
-dontwarn net.schmizz.**
-dontwarn com.hierynomus.**
-dontwarn org.slf4j.**
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
-dontwarn sun.security.**
-dontwarn com.jcraft.jzlib.**
-dontwarn net.i2p.crypto.eddsa.**
-keep class net.i2p.crypto.eddsa.** { *; }

# NanoHTTPD (serves videos to TVs on the network) is small and partly reflective; keep it whole.
-keep class org.nanohttpd.** { *; }
-keep class fi.iki.elonen.** { *; }
-dontwarn fi.iki.elonen.**

# Crash reports stay readable without shipping a mapping file.
-keepattributes SourceFile, LineNumberTable
-renamesourcefileattribute SourceFile
