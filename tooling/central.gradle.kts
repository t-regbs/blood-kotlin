import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.plugins.signing.SigningExtension

val publishing = extensions.getByType<PublishingExtension>()
val publications = publishing.publications.withType<MavenPublication>()
val repositoryUrl = "https://github.com/t-regbs/blood-kotlin"
publications.configureEach {
    val marker = name.endsWith("PluginMarkerMaven")
    pom {
        name.set(if (marker) "Blood Gradle plugin marker" else "Blood Kotlin Gradle plugin")
        description.set("Compile Blood and generate Kotlin bindings for Android and Kotlin Multiplatform.")
        url.set(repositoryUrl)
        licenses {
            license {
                name.set("Apache License, Version 2.0")
                url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                distribution.set("repo")
            }
        }
        scm {
            url.set(repositoryUrl)
            connection.set("scm:git:$repositoryUrl.git")
            developerConnection.set("scm:git:$repositoryUrl.git")
        }
        developers {
            developer {
                id.set("t-regbs")
                name.set("Timilehin Aregbesola")
                url.set("https://github.com/t-regbs")
            }
        }
    }
}

tasks.withType<Jar>().configureEach {
    from("../LICENSE") { into("META-INF") }
}

if (providers.gradleProperty("centralRelease").orNull == "true") {
    val release = version.toString()
    require(release.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9_.-]*")) &&
        !release.endsWith("-SNAPSHOT", ignoreCase = true)) { "Set bloodVersion to a Maven release version." }

    extensions.configure<JavaPluginExtension> { withSourcesJar() }
    val docsJar = tasks.register<Jar>("centralDocsJar") {
        archiveClassifier.set("javadoc")
        from("../README.md")
        from("../docs") {
            include("*.md")
            into("docs")
        }
    }
    publications.configureEach {
        if (name == "pluginMaven") artifact(docsJar)
    }
    pluginManager.apply("signing")
    extensions.configure<SigningExtension> {
        val key = providers.environmentVariable("SIGNING_KEY").orNull
        val password = providers.environmentVariable("SIGNING_PASSWORD").orNull
        if (key == null && password == null) {
            useGpgCmd()
        } else {
            require(!key.isNullOrBlank() && !password.isNullOrBlank()) {
                "Set both SIGNING_KEY and SIGNING_PASSWORD for in-memory signing."
            }
            useInMemoryPgpKeys(key, password)
        }
        sign(publishing.publications)
    }

    val repository = layout.buildDirectory.dir("central-repository")
    val groupPath = group.toString().replace('.', '/')
    publishing.repositories.maven {
        name = "centralStaging"
        url = uri(repository)
    }
    tasks.register<Zip>("centralBundle") {
        group = "publishing"
        description = "Assemble a signed ZIP for the Central Portal."
        dependsOn("publishAllPublicationsToCentralStagingRepository")
        from(repository) {
            include("$groupPath/*/$release/*")
            include("${groupPath.substringBeforeLast('/')}/com.timiaregbesola.blood.gradle.plugin/$release/*")
            exclude("**/*.asc.*")
        }
        archiveFileName.set("blood-android-$release-central.zip")
        destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    }
}
