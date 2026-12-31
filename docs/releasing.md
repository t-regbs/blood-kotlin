# Release blood-kotlin

Merging the bot's release PR authorizes [permanent publication on Maven Central](https://central.sonatype.org/publish/requirements/immutability/). Set up the four secrets below before merging the first release PR. Merging a compiler update or the release workflow itself cannot publish a plugin version.

## One-time setup

Use a trusted terminal with GitHub CLI and GnuPG installed. Keep secret values out of chat, Git, command arguments and build logs. Run each command separately so you can answer the hidden prompts.

### 1. Check GitHub

In [Settings → Environments](https://github.com/t-regbs/blood-kotlin/settings/environments), open `maven-central`. Under deployment branches and tags, allow only the **branch** `main`. Use **environment secrets** for the values below. In [Actions settings](https://github.com/t-regbs/blood-kotlin/settings/actions), allow GitHub Actions to create pull requests.

Only merge trusted code to `main`. Protect that branch and review changes to workflows, build scripts and the Gradle wrapper. An environment reviewer can add another approval if desired.

### 2. Get the Central Portal token

Sign in to the [Central Portal](https://central.sonatype.com/) with publishing access to the `com.timiaregbesola` namespace. On [User Tokens](https://central.sonatype.com/usertoken), select **Generate User Token**, name it for this repository and choose an expiration. Save both generated values in your password manager. Sonatype [shows them only once](https://central.sonatype.org/publish/generate-portal-token/).

Run the first command and enter the **token username**, then run the second and enter the **token password**. Your website login and password will not work.

```sh
gh secret set CENTRAL_USERNAME --repo t-regbs/blood-kotlin --env maven-central
gh secret set CENTRAL_PASSWORD --repo t-regbs/blood-kotlin --env maven-central
```

### 3. Supply the release signing key

Use a dedicated, passphrase-protected OpenPGP primary key with signing capability and a public key available to [Maven Central](https://central.sonatype.org/publish/requirements/gpg/). The key used for the previous release can be reused. Keep a secure backup. If it is also a personal identity key, create a separate publishing key and publish **only its public half** following Sonatype's instructions.

```sh
gpg --list-secret-keys --keyid-format LONG --fingerprint
```

Confirm the full fingerprint, validity and signing capability. Replace the placeholder below with that fingerprint. The export transfers an encrypted, ASCII-armored copy of the private key to GitHub. Run the entire pipeline together. Never print the exported key in the terminal or paste it into a PR.

```sh
fingerprint='FULL_PRIMARY_KEY_FINGERPRINT'
export GPG_TTY="$(tty)"
set -o pipefail
gpg --armor --export-secret-keys "$fingerprint" | gh secret set SIGNING_KEY --repo t-regbs/blood-kotlin --env maven-central
```

Enter the key's passphrase in the next command. GitHub's [secret command](https://cli.github.com/manual/gh_secret_set) encrypts the values before upload.

```sh
gh secret set SIGNING_PASSWORD --repo t-regbs/blood-kotlin --env maven-central
gh secret list --repo t-regbs/blood-kotlin --env maven-central
```

Confirm that the list contains all four names. The list verifies presence only. Rotate expiring token pairs together and update both signing secrets when rotating the key.

Keep all four values in `maven-central`. [GitHub requires the caller to pass environment secrets](https://docs.github.com/en/actions/how-tos/reuse-automations/reuse-workflows#using-inputs-and-secrets-in-a-reusable-workflow) to a reusable workflow. If a value is empty, check the named mappings in `android.yml` and the required secrets under `workflow_call` in `release.yml` before rotating credentials.

## Review and publish

1. After [Build and test](../.github/workflows/android.yml) passes on `main`, the [release workflow](../.github/workflows/release.yml) compares the plugin with its last release tag. A new compiler proposes a minor bump. Other changes in `tooling/src/main`, `tooling/build.gradle.kts` or `gradle/libs.versions.toml` propose a patch. Documentation-only changes alone do not need a release.
2. Review the bot's `automation/release-X.Y.Z` PR. Check both plugin IDs, the compiler pin, installation examples and [changelog](../CHANGELOG.md). You can refine the release notes, keeping the compiler requirement. Select **Approve workflows to run** if GitHub prompts you. Wait for CI to pass.
3. Merge when ready. CI verifies the actual merge commit, the PR author and branch, the version increase and the changed files. Only the signing and upload job uses `maven-central`. [Gradle signs in memory](https://docs.gradle.org/current/userguide/signing_plugin.html) and the [Central Portal API](https://central.sonatype.org/publish/publish-portal-api/) validates and publishes the implementation and both plugin markers.
4. Check the workflow summary for the deployment ID. After Central reports all three coordinates published, a separate job tags the exact merge commit and creates the [GitHub release](https://github.com/t-regbs/blood-kotlin/releases) with the reviewed notes.

Only one release PR should be open. If the proposal is stale or you want a different version, close it, save any edits and delete its bot branch. Run **Actions → Release Gradle plugins → Run workflow** on `main` and select `auto`, `patch`, `minor` or `major`. A manual run only opens a proposal.

## Recover an interrupted release

- **Before upload**, correct the configuration and re-run failed jobs on the original merge run. If the workflow itself needed a fix, a rerun would still use the old workflow. After merging the fix, confirm that upload was skipped and no deployment exists. Run **Build and test → Run workflow** on `main` and enter the full merge SHA of the bot's release PR. This rebuilds and publishes that commit after Linux, macOS and release validation pass. The commit must be the latest change to the version catalog on the first-parent history of `main` and its version must be untagged.
- **After an upload attempt**, check the Central Portal first. If the deployment exists, set a temporary **environment variable** named `CENTRAL_DEPLOYMENT_ID` in `maven-central` to the UUID from the portal or workflow summary. Re-run failed jobs on the same commit. The job checks that deployment without uploading again. Remove the variable after the run. If Central rejected the upload, inspect its validation errors and fix the cause before trying another upload.
- **After Central publishes**, if only the GitHub release failed, re-run the failed GitHub release job. Never move an existing tag or try to overwrite a published version. New proposals wait for the current release tag.
