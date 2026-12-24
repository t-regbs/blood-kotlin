import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins { alias(libs.plugins.kotlin.multiplatform) }

kotlin {
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser()
        nodejs()
        binaries.executable()
    }
    sourceSets.commonMain.dependencies { implementation(project(":shared")) }
}
