# One-time signing setup. Run on your own Windows PC; never commit the key.
$ErrorActionPreference = 'Stop'
$repo = 'ChrisTorng/LivePerformer'
$dir = Join-Path $env:LOCALAPPDATA 'LivePerformerSigning'
$key = Join-Path $dir 'liveperformer.p12'
$cert = Join-Path $dir 'liveperformer-cert.der'
# Windows 10/11 built-in PKI module; no Java or Android SDK needed.
if (-not (Get-Command New-SelfSignedCertificate -ErrorAction SilentlyContinue) -or
    -not (Get-Command Export-PfxCertificate -ErrorAction SilentlyContinue)) {
    throw 'Run this script in Windows PowerShell 5.1 (powershell.exe).'
}
if (-not (Get-Command gh -ErrorAction SilentlyContinue)) { throw 'Install GitHub CLI (winget install GitHub.cli) first.' }
function Check-Exit { if ($LASTEXITCODE -ne 0) { throw "Command failed (exit $LASTEXITCODE)." } }
gh auth status
if ($LASTEXITCODE -ne 0) { gh auth login --web; Check-Exit }
$secretNames = gh secret list --repo $repo --json name | ConvertFrom-Json
Check-Exit
$vars = gh variable list --repo $repo --json name,value | ConvertFrom-Json
Check-Exit
$pin = ($vars | Where-Object name -eq 'LIVEPERFORMER_SIGNING_CERT_SHA256').value
if (!(Test-Path $key) -and ($pin -or ($secretNames | Where-Object { $_.name -like 'LIVEPERFORMER_SIGNING_*' }))) {
    throw 'Signing configuration already exists. Restore the ORIGINAL local keystore; do not generate another key.'
}
New-Item -ItemType Directory -Path $dir -Force | Out-Null
$secure = Read-Host 'Keystore password (save in your password manager, at least 12 characters)' -AsSecureString
$ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
try { $env:LIVEPERFORMER_LOCAL_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr) }
finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr) }
try {
    if ($env:LIVEPERFORMER_LOCAL_PASSWORD -notmatch '^[!-~]{12,128}$') { throw 'Use 12-128 printable ASCII characters without spaces.' }
    if (!(Test-Path $key)) {
        $confirm = Read-Host 'Repeat password' -AsSecureString
        $p = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($confirm)
        try { if ([Runtime.InteropServices.Marshal]::PtrToStringBSTR($p) -cne $env:LIVEPERFORMER_LOCAL_PASSWORD) { throw 'Passwords differ.' } }
        finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($p) }
        $generated = New-SelfSignedCertificate -Type Custom -Subject 'CN=LivePerformer, O=LivePerformer, C=TW' -FriendlyName 'liveperformer' -CertStoreLocation 'Cert:\CurrentUser\My' -Provider 'Microsoft Software Key Storage Provider' -KeyAlgorithm RSA -KeyLength 3072 -HashAlgorithm SHA256 -KeyUsage DigitalSignature -KeyExportPolicy ExportableEncrypted -NotAfter (Get-Date).AddYears(40)
        $tempKey = "$key.tmp.pfx"
        try {
            Export-PfxCertificate -Cert $generated -FilePath $tempKey -Password $secure -ChainOption EndEntityCertOnly -CryptoAlgorithmOption AES256_SHA256 | Out-Null
            $testPfx = Get-PfxData -FilePath $tempKey -Password $secure
            if (@($testPfx.EndEntityCertificates).Count -ne 1 -or $testPfx.EndEntityCertificates[0].Thumbprint -ne $generated.Thumbprint) {
                throw 'PFX export verification failed.'
            }
            Move-Item -LiteralPath $tempKey -Destination $key
        }
        finally { if (Test-Path $tempKey) { Remove-Item -LiteralPath $tempKey -Force } }
        # The certificate also remains in the current user's personal certificate store.
    }
    $pfx = Get-PfxData -FilePath $key -Password $secure
    $certificates = @($pfx.EndEntityCertificates)
    if ($certificates.Count -ne 1) { throw 'Expected exactly one signing certificate in the PKCS12.' }
    [IO.File]::WriteAllBytes($cert, $certificates[0].RawData)
    $fingerprint = (Get-FileHash $cert -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($pin -and $pin.ToLowerInvariant() -ne $fingerprint) { throw 'Existing certificate pin does not match this key. Nothing was changed.' }
    if (!$pin) {
        gh variable set LIVEPERFORMER_SIGNING_CERT_SHA256 --repo $repo --body $fingerprint
        Check-Exit
    }
    [Convert]::ToBase64String([IO.File]::ReadAllBytes($key)) | gh secret set LIVEPERFORMER_SIGNING_KEYSTORE_B64 --repo $repo
    Check-Exit
    $env:LIVEPERFORMER_LOCAL_PASSWORD | gh secret set LIVEPERFORMER_SIGNING_PASSWORD --repo $repo
    Check-Exit
    Write-Host "Certificate SHA-256: $fingerprint"
    Write-Host "IMPORTANT: back up $key and the password separately. Never upload the key publicly."
    Write-Host 'Signing configured. After the signing workflow is merged into main, dispatch Android CI manually.'
}
finally { Remove-Item Env:LIVEPERFORMER_LOCAL_PASSWORD -ErrorAction SilentlyContinue }
