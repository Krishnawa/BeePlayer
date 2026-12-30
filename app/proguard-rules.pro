# The SMB client and its ciphers find classes by name.
-keep class jcifs.** { *; }
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.bouncycastle.jce.provider.** { *; }
-dontwarn javax.naming.**
-dontwarn javax.security.auth.**
-dontwarn javax.servlet.**
-dontwarn org.ietf.jgss.**
-dontwarn sun.security.**
-dontwarn org.slf4j.**
-dontwarn org.bouncycastle.**
-dontwarn java.lang.management.**
# The AI model runner is called from native code.
-keep class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.**
