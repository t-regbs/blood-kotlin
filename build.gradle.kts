plugins {
    alias(libs.plugins.detekt)
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

dependencies {
    detektPlugins(libs.compose.rules)
}

detekt {
    source.setFrom("tooling/src", fileTree("samples") {
        include("**/src/**/*.kt")
        exclude("**/build/**")
    })
    buildUponDefaultConfig.set(true)
    config.setFrom("config/detekt.yml")
}
