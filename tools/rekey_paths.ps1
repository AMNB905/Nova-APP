param(
    [string]$Kotlin = 'C:\build\AM-music\app\src\main\java\com\am\music\data\security\Secrets.kt',
    [string]$AppendLine = '',
    [switch]$VerifyOnly
)

$ErrorActionPreference = 'Stop'

$SEED_PARTS = @('b8e4','3c7a','d1f9','56ab','0e2d','9f4c','7a15','e30b')
$SEED_ORDER = @(5,2,7,0,4,1,6,3)

function New-Seed {
    $joined = -join ($SEED_ORDER | ForEach-Object { $SEED_PARTS[$_] })
    $joined = $joined + '|am|core'
    return [System.Security.Cryptography.SHA256]::Create().ComputeHash([System.Text.Encoding]::UTF8.GetBytes($joined))
}

function Get-Key([byte[]]$seed, [byte[]]$salt) {
    $buf = New-Object byte[] ($seed.Length + $salt.Length)
    [Array]::Copy($seed, 0, $buf, 0, $seed.Length)
    [Array]::Copy($salt, 0, $buf, $seed.Length, $salt.Length)
    return [System.Security.Cryptography.SHA256]::Create().ComputeHash($buf)
}

function Invoke-Aes([string]$mode, [byte[]]$key, [byte[]]$data) {
    $aes = [System.Security.Cryptography.Aes]::Create()
    $aes.Mode = [System.Security.Cryptography.CipherMode]::ECB
    $aes.Padding = [System.Security.Cryptography.PaddingMode]::PKCS7
    $aes.Key = $key
    if ($mode -eq 'enc') {
        return $aes.CreateEncryptor().TransformFinalBlock($data, 0, $data.Length)
    } else {
        return $aes.CreateDecryptor().TransformFinalBlock($data, 0, $data.Length)
    }
}

function Open-Blob([string]$blob, [byte[]]$seed) {
    $raw = [Convert]::FromBase64String($blob)
    $salt = $raw[0..7]
    $body = $raw[8..($raw.Length - 1)]
    $key = Get-Key $seed $salt
    $plain = Invoke-Aes 'dec' $key $body
    return [System.Text.Encoding]::UTF8.GetString($plain)
}

function Seal-Blob([string]$plain, [byte[]]$seed) {
    $salt = New-Object byte[] 8
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    $rng.GetBytes($salt)
    $key = Get-Key $seed $salt
    $body = Invoke-Aes 'enc' $key ([System.Text.Encoding]::UTF8.GetBytes($plain))
    $all = New-Object byte[] ($salt.Length + $body.Length)
    [Array]::Copy($salt, 0, $all, 0, 8)
    [Array]::Copy($body, 0, $all, 8, $body.Length)
    return [Convert]::ToBase64String($all)
}

$src = [System.IO.File]::ReadAllText($Kotlin)
$m = [regex]::Match($src, 'PATHS_BLOB = "([^"]+)"')
if (-not $m.Success) { throw 'PATHS_BLOB not found' }
$blob = $m.Groups[1].Value

$seed = New-Seed
$text = Open-Blob $blob $seed

if ($VerifyOnly) {
    Write-Output $text
    return
}

if ($AppendLine -ne '') {
    if ($text -match ('(?m)^' + [regex]::Escape($AppendLine) + '$')) {
        Write-Output 'ALREADY_PRESENT'
        return
    }
    $text = $text.TrimEnd("`r", "`n") + "`n" + $AppendLine
}

$newBlob = Seal-Blob $text $seed
$updated = $src.Replace('PATHS_BLOB = "' + $blob + '"', 'PATHS_BLOB = "' + $newBlob + '"')
if ($updated -eq $src) { throw 'replacement failed' }
[System.IO.File]::WriteAllText($Kotlin, $updated, (New-Object System.Text.UTF8Encoding($false)))

Write-Output '---PLAIN---'
Write-Output $text
Write-Output '---NEWBLOB---'
Write-Output $newBlob
