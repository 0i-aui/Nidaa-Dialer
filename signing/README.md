# Release signing key

`dialer.keystore.b64` is a dedicated signing key kept in this private
repository so CI builds install over previous builds instead of forcing
an uninstall (each CI runner otherwise generates a different debug key).
The previous key was retired after its passwords were removed from the
repository and it became unusable for CI signing; the current key was
generated for version 0.6.0 (Color-Dialer), alias `dialer`.

The passwords are never tracked: CI reads them from GitHub Actions
secrets (`DIALER_STORE_PASSWORD`, `DIALER_KEY_ALIAS`,
`DIALER_KEY_PASSWORD`) and local builds from the git-ignored
`local.properties` (`dialer.storePassword`, `dialer.keyAlias`,
`dialer.keyPassword`). A partial set of secrets is a hard error, never
a silent fallback.

Anyone who can read this repository gets the keystore file, so the
passwords must stay long and secret-only. Move the keystore itself
into GitHub Secrets before sharing the app, publishing it, or adding
anyone to the repository.
