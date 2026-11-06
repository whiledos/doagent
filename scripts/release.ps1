<#
.SYNOPSIS
  Builds a signed release, creates patches from earlier APKs and writes update.json.
  With -Publish it also creates the release on the Git server and uploads every file.

.EXAMPLE
  .\scripts\release.ps1 -From C:\old\DoAgent-0.1.0.apk -Publish -Notes "Faster model picker"

Signing: set DOAGENT_KEYSTORE (path to the .jks) and DOAGENT_KEYSTORE_PASSWORD in your user environment.
Publishing: uses the credential Git already stores for the server (Git Credential Manager). Nothing is printed.
#>
param(
    [string[]]$From = @(),
    [switch]$Publish,
    [string]$Notes = "",
    [string]$Server = "https://git.whiledo.xyz",
    [string]$Repo = "whileAI/DoAgent",
    [switch]$NoBuild   # reuse dist\v<version> as it is, so the published APK is exactly the one you installed
)
$ErrorActionPreference = "Continue"   # native tools (gradle, git) write warnings to stderr; failures are checked explicitly
$root = Split-Path $PSScriptRoot -Parent
Set-Location $root

$gradle = Get-Content "$root\app\build.gradle.kts" -Raw
$code = [int]([regex]::Match($gradle, 'versionCode\s*=\s*(\d+)').Groups[1].Value)
$name = [regex]::Match($gradle, 'versionName\s*=\s*"([^"]+)"').Groups[1].Value
Write-Host "Building DoAgent $name ($code)"

if (-not $env:JAVA_HOME) { $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr" }
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
if (-not $env:DOAGENT_KEYSTORE) { $env:DOAGENT_KEYSTORE = [Environment]::GetEnvironmentVariable("DOAGENT_KEYSTORE", "User") }
if (-not $env:DOAGENT_KEYSTORE_PASSWORD) { $env:DOAGENT_KEYSTORE_PASSWORD = [Environment]::GetEnvironmentVariable("DOAGENT_KEYSTORE_PASSWORD", "User") }
if (-not $env:DOAGENT_KEYSTORE_PASSWORD) { throw "DOAGENT_KEYSTORE_PASSWORD is not set; the APK would be unsigned." }

if (-not $NoBuild) {
    & "$root\gradlew.bat" --no-daemon -q :app:assembleRelease
    if ($LASTEXITCODE -ne 0) { throw "Gradle build failed" }
}

$dist = Join-Path $root "dist\v$name"
New-Item -ItemType Directory -Force $dist | Out-Null
$apkName = "DoAgent-$name.apk"
if (-not $NoBuild) { Copy-Item "$root\app\build\outputs\apk\release\app-release.apk" "$dist\$apkName" -Force }
function Sha($p) { (Get-FileHash $p -Algorithm SHA256).Hash.ToLower() }

$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
$aapt2 = Get-ChildItem "$sdk\build-tools" -Recurse -Filter aapt2.exe | Sort-Object FullName -Descending | Select-Object -First 1

$patches = @()
foreach ($old in $From) {
    $badging = & $aapt2.FullName dump badging $old | Out-String
    $fromCode = [int]([regex]::Match($badging, "versionCode='(\d+)'").Groups[1].Value)
    if ($fromCode -eq $code) { continue }
    $patchName = "DoAgent-$fromCode-to-$code.patch"
    & "$root\gradlew.bat" --no-daemon -q -p "$root\tools\patcher" run --args="`"$old`" `"$dist\$apkName`" `"$dist\$patchName`""
    if ($LASTEXITCODE -ne 0) { throw "Patch generation failed for $old" }
    $patches += [ordered]@{ from = $fromCode; name = $patchName; size = (Get-Item "$dist\$patchName").Length; sha256 = (Sha "$dist\$patchName") }
}

$manifest = [ordered]@{
    versionCode = $code
    versionName = $name
    notes       = $Notes
    apk         = [ordered]@{ name = $apkName; size = (Get-Item "$dist\$apkName").Length; sha256 = (Sha "$dist\$apkName") }
    patches     = @($patches)
}
$json = $manifest | ConvertTo-Json -Depth 6
[IO.File]::WriteAllText("$dist\update.json", $json, (New-Object Text.UTF8Encoding($false)))
Write-Host "Wrote $dist"

if ($Publish) {
    Add-Type -AssemblyName System.Net.Http
    $inFile = [IO.Path]::GetTempFileName()
    [IO.File]::WriteAllText($inFile, "protocol=https`nhost=$(([uri]$Server).Host)`n`n", (New-Object Text.UTF8Encoding($false)))
    $env:GIT_TERMINAL_PROMPT = "0"
    $cred = cmd /c "git credential fill < `"$inFile`" 2>nul"
    Remove-Item $inFile -Force
    $u = ($cred | Where-Object { $_ -like "username=*" }) -replace "^username=", ""
    $p = ($cred | Where-Object { $_ -like "password=*" }) -replace "^password=", ""
    if (-not $u -or -not $p) { throw "No stored Git credential for $Server" }
    $http = New-Object System.Net.Http.HttpClient
    $http.DefaultRequestHeaders.Authorization = New-Object System.Net.Http.Headers.AuthenticationHeaderValue("Basic", [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("${u}:$p")))
    $http.Timeout = [TimeSpan]::FromMinutes(10)
    $api = "$Server/api/v1/repos/$Repo"
    $notesText = if ($Notes) { $Notes } else { "DoAgent $name" }
    $body = @{ tag_name = "v$name"; target_commitish = "main"; name = "DoAgent $name"; body = $notesText; draft = $false; prerelease = $false } | ConvertTo-Json
    $resp = $http.PostAsync("$api/releases", (New-Object System.Net.Http.StringContent($body, [Text.Encoding]::UTF8, "application/json"))).Result
    $text = $resp.Content.ReadAsStringAsync().Result
    if (-not $resp.IsSuccessStatusCode) {
        # the release for this tag may already exist: reuse it and refresh its text
        $resp = $http.GetAsync("$api/releases/tags/v$name").Result
        $text = $resp.Content.ReadAsStringAsync().Result
        if (-not $resp.IsSuccessStatusCode) { throw "Create release failed: $($resp.StatusCode)" }
        $existingId = ($text | ConvertFrom-Json).id
        $patchReq = New-Object System.Net.Http.HttpRequestMessage([System.Net.Http.HttpMethod]::new("PATCH"), "$api/releases/$existingId")
        $patchReq.Content = New-Object System.Net.Http.StringContent((@{ name = "DoAgent $name"; body = $notesText } | ConvertTo-Json), [Text.Encoding]::UTF8, "application/json")
        [void]$http.SendAsync($patchReq).Result
    }
    $id = ($text | ConvertFrom-Json).id
    foreach ($f in Get-ChildItem $dist -File) {
        $form = New-Object System.Net.Http.MultipartFormDataContent
        $stream = [IO.File]::OpenRead($f.FullName)
        $form.Add((New-Object System.Net.Http.StreamContent($stream)), "attachment", $f.Name)
        $r = $http.PostAsync("$api/releases/$id/assets?name=$([uri]::EscapeDataString($f.Name))", $form).Result
        $stream.Dispose()
        if (-not $r.IsSuccessStatusCode) { throw "Upload failed for $($f.Name): $($r.StatusCode)" }
        Write-Host "Uploaded $($f.Name)"
    }
    $p = $null; $cred = $null

    # The app downloads updates through /api/v1/repos/<repo>/raw/..., because release download links sit
    # behind a browser challenge. The files live on a dedicated "updates" branch (v<version>/...).
    $tmp = Join-Path ([IO.Path]::GetTempPath()) "doagent-updates"
    if (Test-Path $tmp) { Remove-Item $tmp -Recurse -Force }
    $remote = "$Server/$Repo.git"
    $env:GIT_TERMINAL_PROMPT = "0"
    $hasBranch = (git ls-remote --heads $remote updates) -ne $null
    if ($hasBranch) { git clone -q --branch updates --single-branch $remote $tmp }
    else {
        git clone -q $remote $tmp
        Push-Location $tmp; git checkout -q --orphan updates; git rm -rf -q . 2>$null; Pop-Location
    }
    New-Item -ItemType Directory -Force "$tmp\v$name" | Out-Null
    Copy-Item "$dist\*" "$tmp\v$name\" -Force
    Push-Location $tmp
    git config user.name "whileAI"; git config user.email "whileAI@users.noreply.git.whiledo.xyz"
    git add -A
    git commit -q -m "Update files for v$name"
    git push -q origin updates
    Pop-Location
    Write-Host "Update files pushed to branch updates (v$name)"
    Write-Host "Release v$name published."
}
