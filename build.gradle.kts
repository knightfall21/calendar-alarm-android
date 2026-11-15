plugins {
    // Android Gradle Plugin 9+ compiles Kotlin itself (built-in Kotlin), so there is no
    // separate org.jetbrains.kotlin.android plugin to declare.
    id("com.android.application") version "9.5.1" apply false
}
