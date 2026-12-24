plugins { alias(libs.plugins.kotlin.multiplatform) }

kotlin {
    macosArm64 {
        binaries.executable { entryPoint = "example.macos.main" }
    }
    sourceSets.commonMain.dependencies { implementation(project(":shared")) }
}
