plugins {
    // 允许 Gradle 在缺少合适 JDK 时自动下载工具链（本机仅有 JDK 11）
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "logcat-lens"
