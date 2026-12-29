$ErrorActionPreference = "Stop"

# Auto-detect Android SDK
$sdk = $env:ANDROID_HOME
if (-not $sdk) { $sdk = $env:ANDROID_SDK_ROOT }
if (-not $sdk) { $sdk = Join-Path $env:LOCALAPPDATA "Android\Sdk" }

$androidJar = Join-Path $sdk "platforms\android-34\android.jar"
if (-not (Test-Path $androidJar)) {
    throw "android.jar not found at $androidJar"
}

$buildTools = Get-ChildItem (Join-Path $sdk "build-tools") | Sort-Object Name -Descending | Select-Object -First 1 -ExpandProperty FullName
$aapt2 = Join-Path $buildTools "aapt2.exe"
$d8 = Join-Path $buildTools "d8.bat"
$zipalign = Join-Path $buildTools "zipalign.exe"
$apksigner = Join-Path $buildTools "apksigner.bat"

# Find keytool if not on PATH
$keytool = (Get-Command keytool -ErrorAction SilentlyContinue).Source
if (-not $keytool) {
    $kt = Get-ChildItem "C:\Program Files\Java" -Recurse -Filter "keytool.exe" -ErrorAction SilentlyContinue | Sort-Object FullName -Descending | Select-Object -First 1
    if ($kt) { $keytool = $kt.FullName }
}

Write-Host "Using SDK: $sdk"
Write-Host "Using build-tools: $buildTools"

if (Test-Path "build") { Remove-Item -Recurse -Force "build" }
New-Item -ItemType Directory -Force -Path "build\gen","build\obj","build\dex","build\res-compiled" | Out-Null

# 1. Compile & link resources + generate R.java
& $aapt2 compile --dir res -o build\res-compiled\
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

$flats = Get-ChildItem "build\res-compiled\*.flat" | ForEach-Object { $_.FullName }
& $aapt2 link -I $androidJar --manifest AndroidManifest.xml --java build\gen -o build\raw.apk @flats
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

# 2. Compile Java sources
$sources = @()
$sources += Get-ChildItem "src" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
$sources += Get-ChildItem "build\gen" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
javac --release 8 -cp $androidJar -d build\obj @sources
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

# 3. Convert bytecode to DEX using d8 (via JAR to avoid Windows cmd line length limit)
$jarExe = (Get-Command jar -ErrorAction SilentlyContinue).Source
if (-not $jarExe) {
    $j = Get-ChildItem "C:\Program Files\Java" -Recurse -Filter "jar.exe" -ErrorAction SilentlyContinue | Sort-Object FullName -Descending | Select-Object -First 1
    if ($j) { $jarExe = $j.FullName }
}
if (-not $jarExe) { throw "jar.exe not found" }
if (Test-Path "build\classes.jar") { Remove-Item -Force "build\classes.jar" }
& $jarExe cf build\classes.jar -C build\obj .
if ($LASTEXITCODE -ne 0) { throw "jar failed" }
& $d8 --min-api 24 --lib $androidJar --output build\dex build\classes.jar
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

# 4. Add classes.dex to APK (using System.IO.Compression)
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
Copy-Item "build\raw.apk" "build\with-dex.apk" -Force
$zip = [System.IO.Compression.ZipFile]::Open((Resolve-Path "build\with-dex.apk").Path, [System.IO.Compression.ZipArchiveMode]::Update)
try {
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, (Resolve-Path "build\dex\classes.dex").Path, "classes.dex", [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
} finally {
    $zip.Dispose()
}

# 5. Zipalign
& $zipalign -f 4 build\with-dex.apk build\aligned.apk
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

# 6. Sign APK
$ksPath = if ($env:KEYSTORE_PATH) { $env:KEYSTORE_PATH } else { "key.jks" }
$ksPass = if ($env:KEYSTORE_PASS) { $env:KEYSTORE_PASS } else { "android" }
$keyAlias = if ($env:KEY_ALIAS) { $env:KEY_ALIAS } else { "k" }
$keyPass = if ($env:KEY_PASS) { $env:KEY_PASS } else { $ksPass }

if (-not (Test-Path $ksPath)) {
    if (-not $keytool) { throw "keytool not found and $ksPath does not exist" }
    & $keytool -genkeypair -keystore $ksPath -storepass $ksPass -keypass $keyPass -alias $keyAlias -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Shiva"
    if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}

& $apksigner sign --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true --ks $ksPath --ks-pass "pass:$ksPass" --ks-key-alias $keyAlias --key-pass "pass:$keyPass" --min-sdk-version 24 --out DataDiary.apk build\aligned.apk
if ($LASTEXITCODE -ne 0) { throw "apksigner sign failed" }

& $apksigner verify -v --min-sdk-version 24 DataDiary.apk
$size = (Get-Item DataDiary.apk).Length
Write-Host ("Built DataDiary.apk successfully ({0:N1} KB)" -f ($size / 1024))
