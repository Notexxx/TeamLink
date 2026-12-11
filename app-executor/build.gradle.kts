import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":client-core"))
    implementation(compose.desktop.currentOs)
}

compose.desktop {
    application {
        mainClass = "teamlink.workspace.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Dmg, TargetFormat.Deb)
            packageName = "TeamLink-Workspace"
            packageVersion = "0.1.0"
            macOS { packageVersion = "1.0.0" }
        }
    }
}
