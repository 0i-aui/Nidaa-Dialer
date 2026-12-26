# Stable signing key (rotated once, Pachat seq 492-501)

`dialer.keystore.b64` is a dedicated signing key kept in this private
repository so CI builds install over previous builds instead of forcing
an uninstall (each CI runner otherwise generates a different debug key).

The first key and its passwords were committed in repository history,
so Ahmed retired it: anyone who could read the history could sign
updates with it. The replacement key was generated once inside CI
from GitHub Secrets (`DIALER_STORE_PASSWORD`, `DIALER_KEY_ALIAS`,
`DIALER_KEY_PASSWORD`) — its passwords have never been in a tracked
file or passed through any agent. Gradle reads them from the
environment in CI, or from the git-ignored `local.properties`
(`dialer.storePassword`, `dialer.keyAlias`, `dialer.keyPassword`) for
local builds. Rotating meant one uninstall/reinstall on Ahmed's
phone; updates after that install over the previous build again.

Anyone who can read this repository gets the keystore file, so the
passwords must stay long and secret-only. Move the keystore itself
into GitHub Secrets before sharing the app, publishing it, or adding
anyone to the repository.
