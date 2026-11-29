import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.4.21"
    kotlin("plugin.compose") version "2.4.21"
    kotlin("plugin.serialization") version "2.4.21"
    id("org.jetbrains.compose") version "1.12.2"
}

group = "com.logcatlens"
version = "1.0.2"

repositories {
    mavenCentral()
    google() // Compose Multiplatform 的 androidx 传递依赖托管在 Google Maven
}

kotlin {
    // 运行 Gradle 9 与编译均需 JDK 17+，本机缺失时由 foojay 自动下载
    jvmToolchain(21)
}

dependencies {
    implementation(compose.desktop.currentOs)
    // adblib 托管在 Google Maven，协议层替代逐条 adb 子进程调用
    implementation("com.android.tools.adblib:adblib:9.5.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
}

/**
 * 开发期独立启动：进程名显示为 LogLens-dev.exe（复制工具链 java.exe 改名，jpackage 同款思路），
 * 且进程脱离 Gradle 生命周期——手动杀掉 Gradle 的 java 进程不会连坐应用。
 * 运行日志输出到 build/dev-run/loglens-dev.log。
 */
tasks.register("devRun") {
    group = "application"
    description = "以独立进程启动 LogLens（进程名 LogLens-dev.exe，不随 Gradle 退出/被杀）"
    dependsOn(tasks.jar)
    doLast {
        val mainCp = sourceSets.main.get().runtimeClasspath.asPath
        // Gradle 9 移除了 launchFor 查询 API；改用运行 Gradle 的 JVM（本工作流固定以工具链 JDK 21 启动）
        val jvmMajor = System.getProperty("java.version").substringBefore('.').toIntOrNull() ?: 0
        require(jvmMajor >= 21) {
            "devRun 需在 JDK 21+ 上运行 Gradle（当前 ${System.getProperty("java.version")}），请先设置 JAVA_HOME 指向 JDK 21"
        }
        val javaHome = System.getProperty("java.home")
        val javaExe = File(javaHome, "bin/java.exe")
        require(javaExe.isFile) { "未找到 java.exe: $javaExe" }

        // 副本必须与 java.exe 同目录（DLL 按启动器自身路径解析）
        val launcher = File(javaExe.parentFile, "LogLens-dev.exe")
        if (!launcher.isFile) {
            javaExe.copyTo(launcher, overwrite = false)
            println("已创建启动器副本: $launcher")
        }

        val runDir = layout.buildDirectory.dir("dev-run").get().asFile.apply { mkdirs() }
        val logFile = File(runDir, "loglens-dev.log")
        ProcessBuilder(
            listOf(
                launcher.absolutePath,
                "-Dfile.encoding=UTF-8",
                "-cp", mainCp,
                "com.logcatlens.MainKt",
            )
        )
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(logFile))
            .start()

        println("LogLens 已独立启动：进程名 LogLens-dev.exe，与 Gradle 生命周期解耦")
        println("运行日志: $logFile")
    }
}

val isMacOs = System.getProperty("os.name").lowercase().contains("mac")
val isWindows = System.getProperty("os.name").lowercase().contains("windows")

// 打包用的 JDK 必须与编译工具链一致，否则生成的运行时镜像版本低于 class 文件版本，
// 安装后启动时报 UnsupportedClassVersionError。
val packagingJdkHome = javaToolchains.launcherFor {
    languageVersion.set(JavaLanguageVersion.of(21))
}.get().metadata.installationPath.asFile.absolutePath

compose.desktop {
    application {
        mainClass = "com.logcatlens.MainKt"
        javaHome = packagingJdkHome

        nativeDistributions {
            // 打包任务只能在本机系统上运行：macOS 用 Dmg/Pkg，Windows 用 Exe/Msi/AppImage，
            // Linux 用 Deb/Rpm/AppImage。
            targetFormats(
                *(when {
                    isMacOs -> arrayOf(TargetFormat.Dmg, TargetFormat.Pkg)
                    isWindows -> arrayOf(TargetFormat.AppImage, TargetFormat.Exe, TargetFormat.Msi)
                    else -> arrayOf(TargetFormat.AppImage, TargetFormat.Deb, TargetFormat.Rpm)
                })
            )
            packageName = "LogLens"
            packageVersion = "1.0.2"
            vendor = "LogLens"

            if (isMacOs) {
                macOS {
                    bundleID = "com.logcatlens.loglens"
                }
            }
        }
    }
}
