# Stable signing key (option B, Ahmed's decision, Pachat seq 480)

`dialer.keystore.b64` is a dedicated signing key kept in this private
repository so CI builds install over previous builds instead of forcing
an uninstall (each CI runner otherwise generates a different debug key).
Anyone who can read this repository can sign updates with it. Move to a
release key in GitHub Secrets before sharing the app, publishing it, or
adding anyone to the repository.
