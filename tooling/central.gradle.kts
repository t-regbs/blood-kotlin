import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.plugins.signing.SigningExtension

val publishing = extensions.getByType<PublishingExtension>()
val publications = publishing.publications.withType<MavenPublication>()
publications.configureEach {
    val marker = name.endsWith("PluginMarkerMaven")
    pom {
        name.set(if (marker) "Blood Gradle plugin marker" else "Blood Kotlin Gradle plugin")
        description.set("Compile Blood and generate Kotlin bindings for Android and Kotlin Multiplatform.")
        developers {
            developer {
                id.set("t-regbs")
                name.set("Timilehin Aregbesola")
                url.set("https://github.com/t-regbs")
            }
        }
    }
}

if (providers.gradleProperty("centralRelease").orNull == "true") {
    fun releaseProperty(key: String) = providers.gradleProperty(key).orNull?.trim()?.takeIf { it.isNotEmpty() }
        ?: throw GradleException("Set -P$key when building the Maven Central bundle.")

    val release = releaseProperty("bloodVersion")
    require(release == version.toString() && release.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9_.-]*")) &&
        !release.endsWith("-SNAPSHOT", ignoreCase = true)) { "Set bloodVersion to a Maven release version." }
    val repo = releaseProperty("bloodRepositoryUrl").trimEnd('/')
    val licenseName = releaseProperty("bloodLicenseName")
    val licenseUrl = releaseProperty("bloodLicenseUrl")
    for (value in listOf(repo, licenseUrl)) {
        val link = java.net.URI(value)
        require(link.scheme == "https" && link.host != null && link.userInfo == null) {
            "Use HTTPS repository and license URLs without credentials."
        }
    }

    extensions.configure<JavaPluginExtension> { withSourcesJar() }
    val docsJar = tasks.register<Jar>("centralDocsJar") {
        archiveClassifier.set("javadoc")
        from("../README.md", "../docs/installation.md")
    }
    publications.configureEach {
        if (name == "pluginMaven") artifact(docsJar)
        pom {
            url.set(repo)
            licenses {
                license {
                    name.set(licenseName)
                    url.set(licenseUrl)
                }
            }
            scm {
                url.set(repo)
                connection.set("scm:git:$repo.git")
                developerConnection.set("scm:git:$repo.git")
            }
        }
    }
    pluginManager.apply("signing")
    extensions.configure<SigningExtension> {
        useGpgCmd()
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
        description = "Assemble a signed local ZIP for manual Central Portal upload."
        dependsOn("publishAllPublicationsToCentralStagingRepository")
        from(repository) {
            include("$groupPath/*/$release/*")
            include("${groupPath.substringBeforeLast('/')}/com.timilehinaregbesola.blood.gradle.plugin/$release/*")
            exclude("**/*.asc.*")
        }
        archiveFileName.set("blood-android-$release-central.zip")
        destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    }
}
