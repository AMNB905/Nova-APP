<#
.SYNOPSIS
  用 Tinker 官方 CLI 生成热修复补丁包（不依赖已过时的 Gradle 插件）。

.DESCRIPTION
  输入两个**已签名**的 release APK：
    -OldApk  线上那一版（用户手机上装着的基线）
    -NewApk  修好之后的包，versionCode 必须与基线相同
  输出补丁 APK（可选自动签名）以及可直接填进服务端 patch.json 的字段。

  前置条件：
    1. 两个 APK 的 AndroidManifest 里都有 TINKER_ID meta-data
       （本项目由 app/build.gradle.kts 的 manifestPlaceholders 自动写入，值 = versionCode）；
    2. 补丁 APK 必须用**和 App 相同的签名证书**签（Tinker 应用前会比对）；
    3. Tinker CLI jar 从官方 Release 下载：
       https://github.com/Tencent/tinker/releases （tinker-patch-cli-*.jar）

.EXAMPLE
  .\tools\make_hotfix.ps1 -OldApk .\releases\AMMusic-0.8.25-238.apk `
      -NewApk .\dist\AMMusic-0.8.25-hotfix.apk -PatchId 1 `
      -Apksigner C:\Android\Sdk\build-tools\36.0.0\apksigner.bat `
      -SignKey C:\keystore\New_Key.pk8 -SignCert C:\keystore\New_Key.x509.pem
#>
param(
    [Parameter(Mandatory = $true)][string]$OldApk,
    [Parameter(Mandatory = $true)][string]$NewApk,
    [Parameter(Mandatory = $true)][int]$PatchId,
    [string]$OutDir = "dist\hotfix",
    [string]$TinkerCli = "tools\tinker-patch-cli.jar",
    [string]$Apksigner = "",
    [string]$SignKey = "",
    [string]$SignCert = "",
    [string]$Aapt2 = ""
)

$ErrorActionPreference = "Stop"

function Resolve-Full([string]$Path) {
    if (-not (Test-Path $Path)) { throw "找不到文件：$Path" }
    return (Resolve-Path $Path).Path
}

function Find-Aapt2 {
    if ($script:Aapt2 -and (Test-Path $script:Aapt2)) { return (Resolve-Path $script:Aapt2).Path }
    $sdkCandidates = @("C:\Android\Sdk", $env:ANDROID_HOME, $env:ANDROID_SDK_ROOT) | Where-Object { $_ -and (Test-Path $_) }
    foreach ($sdk in $sdkCandidates) {
        $bt = Join-Path $sdk "build-tools"
        if (-not (Test-Path $bt)) { continue }
        $exe = Get-ChildItem $bt -Recurse -Filter "aapt2.exe" -ErrorAction SilentlyContinue |
            Sort-Object FullName -Descending | Select-Object -First 1
        if ($exe) { return $exe.FullName }
    }
    throw "找不到 aapt2：用 -Aapt2 指定，或确认 Android SDK build-tools 已安装"
}

# 从 APK 清单里读 versionCode 与 TINKER_ID（aapt2 xmltree 输出是分行的文本）
function Read-ApkFacts([string]$Apk, [string]$Aapt2Path) {
    $versionCode = $null
    $badging = & $Aapt2Path dump badging $Apk 2>$null
    foreach ($line in $badging) {
        if ($line -match "versionCode='(\d+)'") { $versionCode = [int]$Matches[1]; break }
    }
    $xml = & $Aapt2Path dump xmltree --file AndroidManifest.xml $Apk 2>$null
    $tinkerId = $null
    for ($i = 0; $i -lt $xml.Count; $i++) {
        if ($xml[$i] -match '"TINKER_ID"') {
            for ($j = $i + 1; $j -lt [Math]::Min($i + 4, $xml.Count); $j++) {
                if ($xml[$j] -match ':value\(0x[0-9a-f]+\)="([^"]*)"') { $tinkerId = $Matches[1]; break }
            }
            break
        }
    }
    return [PSCustomObject]@{ VersionCode = $versionCode; TinkerId = $tinkerId }
}

$oldPath = Resolve-Full $OldApk
$newPath = Resolve-Full $NewApk
$cliPath = Resolve-Full $TinkerCli
$aapt2Path = Find-Aapt2

$old = Read-ApkFacts $oldPath $aapt2Path
$new = Read-ApkFacts $newPath $aapt2Path
if ($null -eq $old.VersionCode -or $null -eq $new.VersionCode) { throw "读不出 versionCode" }
if ($old.VersionCode -ne $new.VersionCode) {
    throw "补丁两侧的 versionCode 必须相同（基线 $($old.VersionCode)，新包 $($new.VersionCode)）：热修复不升版本号"
}
if (-not $old.TinkerId -or $old.TinkerId -ne $new.TinkerId) {
    throw "补丁两侧的 TINKER_ID 不一致（基线 '$($old.TinkerId)'，新包 '$($new.TinkerId)'）：两个 APK 必须来自同一个基线版本"
}

New-Item -ItemType Directory -Force $OutDir | Out-Null
$patchOut = Join-Path $OutDir "patch_out"
if (Test-Path $patchOut) { Remove-Item -Recurse -Force $patchOut }

# 配置：只做 dex 补丁（运行时也只开了 TINKER_DEX_MASK），签名交给 apksigner。
# loader 列表 = 补丁里不允许出现的类：
#   com.tencent.tinker.loader.*  Tinker 自己的加载器
#   com.am.music.AMMusicApp     壳 Application（补丁加载前就实例化了）
#   com.am.music.AMMusicAppLike 代理 Application（同上，改它只能发整包）
$configPath = Join-Path $OutDir "tinker_config.xml"
@"
<?xml version="1.0" encoding="UTF-8"?>
<tinkerPatch>
    <issue id="property">
        <ignoreWarning value="false"/>
        <!-- 不在这里签：补丁要用 App 同一把钥匙签，由 apksigner 外部完成 -->
        <useSign value="false"/>
        <isProtectedApp value="false"/>
        <supportHotplugComponent value="false"/>
    </issue>

    <issue id="dex">
        <dexMode value="jar"/>
        <pattern value="classes*.dex"/>
        <loader value="com.tencent.tinker.loader.*"/>
        <loader value="com.am.music.AMMusicApp"/>
        <loader value="com.am.music.AMMusicAppLike"/>
    </issue>

    <issue id="lib">
        <pattern value="lib/*/*.so"/>
    </issue>

    <issue id="resource">
        <pattern value="res/*"/>
        <pattern value="assets/*"/>
        <pattern value="resources.arsc"/>
        <pattern value="AndroidManifest.xml"/>
        <largeModSize value="100"/>
    </issue>

    <issue id="packageConfig">
        <configField name="platform" value="all"/>
        <configField name="patchMessage" value="hotfix $PatchId"/>
    </issue>
</tinkerPatch>
"@ | Set-Content -Path $configPath -Encoding UTF8

Write-Host "生成补丁：基线 $oldPath -> 新包 $newPath"
java -jar $cliPath -old $oldPath -new $newPath -config $configPath -out $patchOut
if ($LASTEXITCODE -ne 0) { throw "Tinker CLI 失败（退出码 $LASTEXITCODE），看 $patchOut 里的日志" }

$rawPatch = Get-ChildItem $patchOut -Recurse -Filter "patch_unsigned.apk" -ErrorAction SilentlyContinue |
    Select-Object -First 1
if (-not $rawPatch) {
    $rawPatch = Get-ChildItem $patchOut -Recurse -Filter "patch*.apk" -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -notmatch "signed|7zip" } | Select-Object -First 1
}
if (-not $rawPatch) { throw "CLI 跑完了但没找到补丁 APK，检查 $patchOut" }

$baseCode = $old.VersionCode
$finalName = "patch-$baseCode-$PatchId.apk"
$finalPath = Join-Path $OutDir $finalName

if ($Apksigner -and $SignKey -and $SignCert) {
    & $Apksigner sign --key $SignKey --cert $SignCert --out $finalPath $rawPatch.FullName
    if ($LASTEXITCODE -ne 0) { throw "apksigner 签名失败（退出码 $LASTEXITCODE）" }
    & $Apksigner verify --print-certs $finalPath | Select-Object -First 3
} else {
    Copy-Item $rawPatch.FullName $finalPath -Force
    Write-Warning "未签名：补丁必须用与 App 相同的证书签名后才能发布（-Apksigner / -SignKey / -SignCert）"
}

$file = Get-Item $finalPath
$sha = (Get-FileHash $finalPath -Algorithm SHA256).Hash.ToLower()

Write-Host ""
Write-Host "补丁产物：$($file.FullName)  ($($file.Length) 字节)"
Write-Host "服务端 patch.json 片段："
@"
{
  "patch": {
    "base": $baseCode,
    "id": $PatchId,
    "name": "hotfix-$PatchId",
    "url": "https://<你的域名>/dl/$finalName",
    "size": $($file.Length),
    "sha256": "$sha",
    "notes": "修复说明"
  }
}
"@
