# SQLCipher
-keep class net.zetetic.** { *; }
-dontwarn net.zetetic.**

# BouncyCastle Argon2id & Ed25519
-keep class org.bouncycastle.crypto.generators.Argon2BytesGenerator { *; }
-keep class org.bouncycastle.crypto.params.Argon2Parameters* { *; }
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.bouncycastle.jce.provider.** { *; }
-dontwarn org.bouncycastle.**

# WireGuard Android Tunnel
-keep class com.wireguard.** { *; }
-dontwarn com.wireguard.**

# Mozilla GeckoView
-keep class org.mozilla.geckoview.** { *; }
-keep class org.mozilla.gecko.** { *; }
-dontwarn org.mozilla.**

# Room schema / entities
-keep class com.veil.vault.core.database.entities.** { *; }

# Strip debug Log.v/Log.d/Log.i calls in release builds
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
