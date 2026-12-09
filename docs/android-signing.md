# Android permanent signing

Android v0.4.25 (versionCode 34) changes from the public development certificate to a new project-specific private certificate. Do not reuse the old key or the My Note key.

## One-time setup (Windows)

Run `scripts/Initialize-Signing.ps1` in Windows PowerShell 5.1 with GitHub CLI authenticated as the repository owner. It generates a PKCS12 private key in %LOCALAPPDATA%\LivePerformerSigning, saves the encrypted key and password in GitHub Actions secrets, and pins the SHA-256 fingerprint in an Actions variable. Back up the key and password separately. Do not commit, share, or upload the private key as an artifact. After these changes are merged into main, run Android CI using workflow_dispatch.

- Secrets: LIVEPERFORMER_SIGNING_KEYSTORE_B64, LIVEPERFORMER_SIGNING_PASSWORD
- Variable: LIVEPERFORMER_SIGNING_CERT_SHA256

The script refuses to replace an existing pinned identity. The CI build uses unsigned APKs; only a separate trusted main-branch signing job has access to the key. The published APK is verified against the fingerprint and historical signed release anchors. Missing configuration or a mismatch prevents publishing. PR builds do not publish installable APKs. New release versions must increase versionCode; signed release assets are not overwritten. Paired Windows/Android releases use successful main builds from the same commit, and verify the Android signature again.

## Migration from old public development signing

The old certificate is compromised by design. Do not treat any old public-key APK as a secure update channel. Android normally rejects installing a new independently signed APK over the old one. Before uninstalling, export all projects and any audio/SoundFont resources using the app's available export/storage features; copy and verify backups outside app-private storage. Do not assume cloud sync has completed. Only after confirming backups, uninstall the old app, install the new signed APK and restore/import the data. Application ID stays unchanged. If a complete backup cannot be verified, do not uninstall yet.

Retire the old dev-signing-key release and mark old development APKs obsolete after the migration build is verified. Deleting the public key does not revoke downloaded copies. This change does not rewrite Git history.
