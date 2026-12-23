# Preparing a Maven Central release

Ordinary builds and the [local installation](installation.md) work without an account or a signing key. The release task produces a ZIP on disk. Upload and publication are separate manual steps.

## Before preparing a release

1. Confirm the publishing account controls `com.timilehinaregbesola` in the [Central Portal](https://central.sonatype.org/register/namespace/). For this namespace Sonatype checks control of `timilehinaregbesola.com`.
2. Choose a release version, confirm the repository and its distribution license, and review the [POM and artifact requirements](https://central.sonatype.org/publish/requirements/). Both the plugin marker and implementation need metadata. Only the implementation needs source and documentation JARs.
3. Configure [Gradle's GnuPG signing](https://docs.gradle.org/current/userguide/signing_plugin.html#sec:using_gpg_agent) and make the public key discoverable as described in [Sonatype's signing guide](https://central.sonatype.org/publish/requirements/gpg/). Keep the private key in the local GnuPG keyring. If multiple keys are available, select the intended key with `signing.gnupg.keyName` in your user Gradle properties.

## Build and inspect the archive

Set `VERSION` to an unused release version. Set `REPOSITORY_URL` to the HTTPS Git repository page without the `.git` suffix and set `LICENSE_NAME` and `LICENSE_URL` to the actual license name and HTTPS terms. These values will appear in both public POMs.

```sh
./gradlew -p tooling centralBundle -PcentralRelease=true \
    -PbloodVersion="$VERSION" \
    -PbloodRepositoryUrl="$REPOSITORY_URL" \
    -PbloodLicenseName="$LICENSE_NAME" \
    -PbloodLicenseUrl="$LICENSE_URL"
unzip -l "tooling/build/distributions/blood-android-$VERSION-central.zip"
```

Review the coordinates, license, sources, README documentation JAR, checksums and detached signatures. The ZIP should contain `blood-android-gradle-plugin` and its Android marker under `com.timilehinaregbesola.blood.android`, plus the multiplatform marker under `com.timilehinaregbesola.blood`. Both markers must reference the same implementation version. Follow the [manual upload instructions](https://central.sonatype.org/publish/publish-portal-upload/) when ready. Review validation results before publishing.

Once published, consumers can add `mavenCentral()` to `pluginManagement.repositories` and use the [appropriate plugin ID](installation.md) with the released version. Keep `google()` and the existing plugin repositories for Android and Kotlin.
