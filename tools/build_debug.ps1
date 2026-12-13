$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem

$project = Split-Path -Parent $PSScriptRoot
$toolchain = Join-Path $project '.toolchain'
$java = (Get-ChildItem -File -Recurse (Join-Path $toolchain 'jdk17') -Filter java.exe |
    Where-Object FullName -Match '\\bin\\java\.exe$' | Select-Object -First 1).FullName
$javaBin = Split-Path -Parent $java
$androidJar = (Get-ChildItem -File -Recurse (Join-Path $toolchain 'platform36') -Filter android.jar |
    Select-Object -First 1).FullName
$buildTools = Split-Path -Parent ((Get-ChildItem -File -Recurse (Join-Path $toolchain 'build36') -Filter aapt2.exe |
    Select-Object -First 1).FullName)
$opencv = Join-Path $toolchain 'opencv'
$opencvJar = Join-Path $opencv 'classes.jar'
$output = (New-Item -ItemType Directory -Force (Join-Path $project 'app\build\manual')).FullName
$compile = (New-Item -ItemType Directory -Force (Join-Path $output 'compile')).FullName
$dex = Join-Path $output 'program.zip'

function Check-Tool([string]$Action) {
    if ($LASTEXITCODE -ne 0) { throw "$Action failed with exit code $LASTEXITCODE" }
}

$xr = Join-Path $toolchain 'openxr'
$xrLoader = Join-Path $xr 'libopenxr_loader.so'
$xrClang = Join-Path $toolchain 'monado-tools\sdk\ndk\26.3.11579264\toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android28-clang++.cmd'
$xrCheck = Join-Path $output 'libparallax-openxr-check.so'
$buildXr = (Test-Path -LiteralPath $xrClang) -and (Test-Path -LiteralPath $xrLoader) -and
    (Test-Path -LiteralPath (Join-Path $xr 'include\openxr\openxr.h'))
if ($buildXr) {
    $xrSource = Join-Path $project 'app\src\main\cpp\openxr_check.cpp'
    & $xrClang '-std=c++17' -O2 -shared -fPIC -static-libstdc++ "-I$(Join-Path $xr 'include')" $xrSource $xrLoader -o $xrCheck
    Check-Tool 'OpenXR pose checker'
}

$sources = @(Get-ChildItem -File -Recurse (Join-Path $project 'app\src\main\java') -Filter '*.java' |
    Select-Object -ExpandProperty FullName)
& (Join-Path $javaBin 'javac.exe') --release 17 -encoding UTF-8 -classpath "$androidJar;$opencvJar" -d $compile @sources
Check-Tool 'javac'
$classes = @(Get-ChildItem -File -Recurse $compile -Filter '*.class' | Select-Object -ExpandProperty FullName)
& $java -cp (Join-Path $buildTools 'lib\d8.jar') com.android.tools.r8.D8 --lib $androidJar --min-api 28 --output $dex @classes $opencvJar
Check-Tool 'D8'

[xml]$manifest = Get-Content -Raw (Join-Path $project 'app\src\main\AndroidManifest.xml')
$manifest.DocumentElement.SetAttribute('package', 'dev.parallax.cv10')
[void]$manifest.manifest.application.SetAttribute('extractNativeLibs', 'http://schemas.android.com/apk/res/android', 'true')
$tmpManifest = Join-Path $output 'AndroidManifest.xml'
$manifest.Save($tmpManifest)
$base = Join-Path $output 'unsigned-unaligned.apk'
& (Join-Path $buildTools 'aapt2.exe') link -I $androidJar --manifest $tmpManifest --debug-mode --min-sdk-version 28 --target-sdk-version 36 --version-code 1 --version-name 0.1.0 -o $base
Check-Tool 'aapt2'

$archive = [IO.Compression.ZipFile]::Open($base, 'Update')
$program = [IO.Compression.ZipFile]::OpenRead($dex)
try {
    foreach ($entry in $program.Entries) {
        $destination = $archive.CreateEntry($entry.FullName)
        $sourceStream = $entry.Open()
        try {
            $destinationStream = $destination.Open()
            try { $sourceStream.CopyTo($destinationStream) }
            finally { $destinationStream.Dispose() }
        } finally { $sourceStream.Dispose() }
    }
    $nativeLibraries = @((Join-Path $opencv 'libopencv_java4.so'), (Join-Path $opencv 'libc++_shared.so'))
    if ($buildXr) { $nativeLibraries += @($xrLoader, $xrCheck) }
    $vendorLibrary = Join-Path $toolchain 'vendor\jniLibs\arm64-v8a\libcv10-kit-slam.so'
    $vendorAsset = Join-Path $toolchain 'vendor\assets\cv10-kit-sdk\libarvr_slam.so'
    if ((Test-Path -LiteralPath $vendorLibrary) -and (Test-Path -LiteralPath $vendorAsset)) {
        $nativeLibraries += $vendorLibrary
        [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
            $archive, $vendorAsset, 'assets/cv10-kit-sdk/libarvr_slam.so')
    }
    foreach ($file in $nativeLibraries) {
        $name = Split-Path -Leaf $file
        [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
            $archive, $file, "lib/arm64-v8a/$name", [IO.Compression.CompressionLevel]::NoCompression)
    }
} finally {
    $program.Dispose()
    $archive.Dispose()
}

$aligned = Join-Path $output 'unsigned.apk'
& (Join-Path $buildTools 'zipalign.exe') -f -P 16 4 $base $aligned
Check-Tool 'zipalign'
$key = Join-Path $toolchain 'parallax-debug.keystore'
if (!(Test-Path -LiteralPath $key)) {
    & (Join-Path $javaBin 'keytool.exe') -genkeypair -keystore $key -alias androiddebugkey -storetype PKCS12 -storepass android -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Parallax Debug'
    Check-Tool 'keytool'
}
$apk = Join-Path $output 'Parallax-debug.apk'
$signer = Join-Path $buildTools 'lib\apksigner.jar'
& $java -jar $signer sign --ks $key --ks-pass pass:android --key-pass pass:android --out $apk $aligned
Check-Tool 'APK signing'
& $java -jar $signer verify $apk
Check-Tool 'APK verification'
Get-Item -LiteralPath $apk
