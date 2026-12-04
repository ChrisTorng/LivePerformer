# LivePerformer Cloudflare synchronization

OneDrive/Entra is discontinued. The apps connect to a private Cloudflare Worker backed by one **private R2 Standard bucket**. GitHub Actions deploys the Worker, but project data never enters GitHub. Existing .lvp files remain local and readable; the old login configuration is ignored.

## One-time account setup

1. In the Cloudflare dashboard open R2 Object Storage, enable R2 and complete any required billing setup. Create the private Standard bucket named `liveperformer-private`. Do not enable public bucket access. Set up an account workers.dev subdomain if needed.
2. In Cloudflare API Tokens create a token scoped to the intended account with Workers Scripts: Edit permission (or the equivalent Workers Editor permission). It is a **deployment** credential, not a device key. Never paste it into source code, a project file, or chat.
3. In the existing GitHub repository under Settings > Secrets and variables > Actions > Secrets, set `CLOUDFLARE_ACCOUNT_ID`, `CLOUDFLARE_API_TOKEN`, and `LIVEPERFORMER_PAIRING_CODE`. The last is a cryptographically random 32-byte lowercase hexadecimal secret (64 characters). Keep the pairing key in your password manager. For example, in Windows PowerShell generate it using:

   ```powershell
   $bytes = New-Object byte[] 32
   $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
   $rng.GetBytes($bytes)
   $rng.Dispose()
   $pairing = -join ($bytes | ForEach-Object { $_.ToString('x2') })
   $pairing | gh secret set LIVEPERFORMER_PAIRING_CODE --repo ChrisTorng/LivePerformer
   $pairing | Set-Clipboard
   ```

   Store the key in your password manager, then clear the clipboard. Set the other two secrets from their original sources using GitHub's UI or the gh CLI; do not print the API token.
4. Run the **Cloudflare sync API** workflow manually on main. The log reports the verified HTTPS Worker URL. Once deployment succeeds, set the Actions repository variable `LIVEPERFORMER_SYNC_ENABLED` to `true` to enable future deployments on source changes. Without this variable the automatic deploy job is skipped; local protocol tests still run.
5. On Windows and Android open Project > Cloud sync. Enter the same Worker URL and pairing key. The server generates a distinct random device token. The apps retain tokens encrypted with Windows DPAPI or Android Keystore. The pairing key is not stored by the apps.

## Protocol

- All requests use HTTPS with a device bearer token; no redirects. R2 keeps only the SHA-256 digest of each device token. Unpairing revokes that device's token.
- Saved .lvp projects have stable UUIDs. A new Save As creates a different UUID. R2 stores immutable JSON manifests, with PCM bytes in content-addressed separate objects. It checks SHA-256 before accepting assets or manifests.
- Latest-head writes are conditional on the known base revision and R2 ETag. A divergent update is stored as an immutable revision without overwriting the head; it can be retrieved from revision history.
- Each device retains a persistent pending queue, with upload retries on startup/when idle and when the project list or cloud dialog opens. Cloud heads are downloaded as separate local files and never overwrite active or edited projects.
- The server is private and single-owner. A device token authorizes access to this owner's entire library. To revoke a lost device an administrator currently needs to remove its token-digest record from R2. Rotating the pairing secret stops new pairing with the old secret but does not revoke existing device tokens.

## Current scope / limitations

This change implements project synchronization and separates embedded PCM recording bytes from revision manifests. Audio is not yet encoded as FLAC; larger assets, SoundFont synchronization, template synchronization, tombstones/deletion, conflict promotion, garbage collection, and automatic replacement of unchanged inactive local files remain future work. Existing Windows audio-track playback and custom SoundFont support are separate unfinished features. The limits are 16 MiB per manifest and 32 MiB per PCM asset; all originals stay local on failure. Device-local playback settings are not intentionally synchronized outside .lvp project content. Unseen remote heads are separate local copies rather than changes to a loaded session.

The workflow includes Worker protocol tests using a fake R2 binding and an actual deployed health/authorization/pair/list/unpair smoke test. Local protocol tests do not prove live R2 deployment or Windows/Android real-device behavior. Actual R2 activation is an account prerequisite.
