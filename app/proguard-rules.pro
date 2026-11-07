# JSch resolves its algorithms by class name at runtime.
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.jcraft.jsch.**
-dontwarn org.slf4j.**
-dontwarn javax.naming.**
-dontwarn org.ietf.jgss.**
-dontwarn sun.security.**
-dontwarn java.lang.management.**
-dontwarn org.apache.logging.log4j.**
-dontwarn com.sun.**
-dontwarn org.newsclub.net.unix.**

# Patch format (BSDIFF40) and its bzip2 reader.
-keep class io.sigpipe.jbsdiff.** { *; }
-keep class org.apache.commons.compress.compressors.bzip2.** { *; }
-dontwarn org.apache.commons.compress.**
-dontwarn org.tukaani.xz.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.objectweb.asm.**

# kotlinx.serialization model classes
-keepclassmembers class xyz.whiledo.doagent.** { *** Companion; }
-keepclasseswithmembers class xyz.whiledo.doagent.** { kotlinx.serialization.KSerializer serializer(...); }

# Built-in terminal unpacks the Alpine image with these
-keep class org.apache.commons.compress.archivers.tar.** { *; }
-keep class org.apache.commons.compress.compressors.gzip.** { *; }
