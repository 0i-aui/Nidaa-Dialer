# Stable signing key (rotated to dialer-release-v3)

`dialer.keystore.b64` is a dedicated signing key kept in this private
repository so CI builds install over previous builds instead of forcing
an uninstall (each CI runner otherwise generates a different debug key).

The first key and its passwords were committed in repository history,
so Ahmed retired it: anyone who could read the history could sign
updates with it. The replacement key is read in CI from GitHub Secrets
(`DIALER_STORE_PASSWORD`, `DIALER_KEY_ALIAS`, `DIALER_KEY_PASSWORD`) —
never hard-code these values in workflow files. A previous workflow
revision exposed the replacement passwords in Git history; rotate all
three GitHub Secrets before creating another release. Gradle reads them
from the environment in CI, or from the git-ignored `local.properties`
(`dialer.storePassword`, `dialer.keyAlias`, `dialer.keyPassword`) for
local builds. The release workflow runs `verifyReleaseSigning` first and
reports whether the store password, alias, or key password is wrong before
Gradle starts packaging. Rotating meant one uninstall/reinstall on Ahmed's
phone; updates after that install over the previous build again.

The current alias is `dialer-release-v3`. This rotation intentionally
requires uninstalling builds signed by the previous key before installing the
new release.

Anyone who can read this repository gets the keystore file, so the
passwords must stay long and secret-only. Move the keystore itself
into GitHub Secrets before sharing the app, publishing it, or adding
anyone to the repository.
