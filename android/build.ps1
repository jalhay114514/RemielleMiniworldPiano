# Android 命令行构建脚本（自备 keystore，口令通过环境变量传入，不写死在文件里）
# 依赖：JDK 17+、Android SDK build-tools 36.0.0、android.jar（platforms/android-34 或更高）
# 用法：
#   $env:ANDROID_SDK = "C:\Android\Sdk"       # 可选，默认 C:\Android\Sdk
#   $env:JAVA_HOME   = "C:\Program Files\Java\jdk-21"  # 可选，默认 C:\Program Files\Java\latest\jdk-21
#   $env:KEYSTORE_PATH = "C:\path\to\my.keystore"
#   $env:KEYSTORE_PASS = "口令"
#   $env:KEY_ALIAS     = "mykey"
#   powershell -ExecutionPolicy Bypass -File build.ps1
$ErrorActionPreference = 'Stop'
if (-not $env:JAVA_HOME) { $env:JAVA_HOME = 'C:\Program Files\Java\latest\jdk-21' }
if (-not $env:ANDROID_SDK) { $env:ANDROID_SDK = 'C:\Android\Sdk' }
$ROOT = Split-Path -Parent $MyInvocation.MyCommand.Path
$BT = Join-Path $env:ANDROID_SDK 'build-tools\36.0.0'
$AJ = Join-Path $env:ANDROID_SDK 'platforms\android-34\android.jar'
$B = Join-Path $ROOT 'build2'
$OUTNAME = '蕾米埃尔の迷你世界自动弹奏工具_v3.1.apk'

if (-not (Test-Path $env:KEYSTORE_PATH)) { throw "请先设置 KEYSTORE_PATH 环境变量指向你的 keystore" }
if (-not $env:KEYSTORE_PASS) { throw "请设置 KEYSTORE_PASS 环境变量" }
if (-not $env:KEY_ALIAS) { $env:KEY_ALIAS = 'mnw' }

Remove-Item $B -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $B, "$B\gen", "$B\classes", "$B\dex" | Out-Null

Write-Host '== aapt2 compile =='
& "$BT\aapt2.exe" compile --dir "$ROOT\res" -o "$B\res.zip"
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }

Write-Host '== aapt2 link =='
$vc = '4'; $vn = '3.1'
& "$BT\aapt2.exe" link -o "$B\base.apk" --manifest "$ROOT\AndroidManifest.xml" -I $AJ --java "$B\gen" --min-sdk-version 24 --target-sdk-version 34 --version-code $vc --version-name $vn "$B\res.zip"
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

$srcs = @()
$srcs += Get-ChildItem "$ROOT\src" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
$srcs += Get-ChildItem "$B\gen" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
Write-Host '== javac =='
$ErrorActionPreference = 'Continue'
& "$env:JAVA_HOME\bin\javac.exe" -encoding UTF-8 -source 8 -target 8 -bootclasspath $AJ -classpath $AJ -d "$B\classes" @srcs 2>&1 | ForEach-Object { Write-Host $_ }
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }
$ErrorActionPreference = 'Stop'

Write-Host '== jar =='
$prev = Get-Location
Set-Location "$B\classes"
& "$env:JAVA_HOME\bin\jar.exe" --create --file "$B\classes.jar" -C "$B\classes" .
Set-Location $prev
if ($LASTEXITCODE -ne 0) { throw 'jar failed' }

Write-Host '== d8 =='
& "$BT\d8.bat" --lib $AJ --release --min-api 24 --output "$B\dex" "$B\classes.jar"
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

Write-Host '== add dex to apk =='
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open("$B\base.apk", 'Update')
$zip.Entries | Where-Object { $_.FullName -like '*.dex' } | ForEach-Object { $_.Delete() }
$entry = $zip.CreateEntry('classes.dex', [System.IO.Compression.CompressionLevel]::NoCompression)
$in = [System.IO.File]::OpenRead("$B\dex\classes.dex")
$out = $entry.Open()
$in.CopyTo($out); $out.Close(); $in.Close(); $zip.Dispose()

Write-Host '== zipalign =='
& "$BT\zipalign.exe" -f -p 4 "$B\base.apk" "$B\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }

Write-Host '== apksigner =='
& "$BT\apksigner.bat" sign --ks $env:KEYSTORE_PATH --ks-pass "pass:$($env:KEYSTORE_PASS)" --ks-key-alias $env:KEY_ALIAS --key-pass "pass:$($env:KEYSTORE_PASS)" --out "$B\$OUTNAME" "$B\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'apksigner failed' }
& "$BT\apksigner.bat" verify --print-certs "$B\$OUTNAME" | Select-Object -First 6
Get-Item "$B\$OUTNAME" | Select-Object Name, Length, LastWriteTime