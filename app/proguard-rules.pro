# Bouncy Castle: only Argon2 is used; keep its classes (reflection-free, but R8 must not strip the digest provider).
-keep class org.bouncycastle.crypto.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
