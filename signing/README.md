# Stable signing key (dialer-release-v4)

Release builds are signed with one stable key so updates install over
previous builds instead of forcing an uninstall/reinstall (which would
also delete recordings kept in private internal storage).

## Where the material lives (since v1.1.0)

- **Keystore**: the `DIALER_KEYSTORE_B64` GitHub Secret (base64 of the
  JKS keystore). Gradle decodes it from the environment in CI. The file
  `signing/dialer.keystore.b64` is a legacy local fallback only: it is
  git-ignored and must never be committed again.
- **Passwords/alias**: `DIALER_STORE_PASSWORD`, `DIALER_KEY_ALIAS`,
  `DIALER_KEY_PASSWORD` GitHub Secrets. Local builds read them from the
  git-ignored `local.properties` (`dialer.storePassword`,
  `dialer.keyAlias`, `dialer.keyPassword`).

Never hard-code these values in workflow files, sources, or chat.

## Residual risk (read before sharing this repo)

Older revisions of this private repository still contain the base64
keystore in git history, and a previous workflow revision exposed
passwords in history. Anyone who ever gains read access to that history
plus the passwords could sign updates. The key was kept (not rotated in
v1.1.0) to preserve install-over updates and on-device recordings.

Before adding any collaborator or publishing the repo: generate a new
keystore, update all four GitHub Secrets, accept one
uninstall/reinstall on the phone (export recordings first), and rotate
the exposed passwords.
