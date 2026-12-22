[CmdletBinding()]
param([switch]$Rebuild, [switch]$BuildOnly, [int]$Port = 0, [switch]$LocalModel)
$ErrorActionPreference = 'Stop'
$homeBefore = $env:JAVA_HOME
$pathBefore = $env:PATH
$kit = Join-Path $env:TEMP 'channel-agent-kit'
function Install-PortableTool([string]$Url, [string]$File, [string]$Sha256) {
    New-Item -ItemType Directory -Force -Path $kit | Out-Null
    $archive = Join-Path $kit $File
    if (!(Test-Path -LiteralPath $archive) -or (Get-FileHash -LiteralPath $archive).Hash -ne $Sha256) {
        Write-Host "Downloading $File into $kit ..."
        & curl.exe --fail --location --retry 2 --output $archive $Url
        if ($LASTEXITCODE -ne 0) { throw "Download failed: $File" }
    }
    if ((Get-FileHash -LiteralPath $archive).Hash -ne $Sha256) { throw "SHA-256 mismatch: $File" }
    & tar.exe -xf $archive -C $kit
    if ($LASTEXITCODE -ne 0) { throw "Cannot unpack $File" }
}
function Test-JdkHome([string]$Dir) {
    if (!$Dir -or !(Test-Path "$Dir\bin\javac.exe") -or !(Test-Path "$Dir\release")) { return $false }
    return [bool](Select-String -LiteralPath "$Dir\release" -Pattern '^JAVA_VERSION="(1[7-9]|[2-9][0-9])(\.|")' -Quiet)
}
Push-Location -LiteralPath $PSScriptRoot
try {
    $java = Join-Path $kit 'jdk17.0.21_1'
    if (Test-JdkHome $env:JAVA_HOME) { $java = $env:JAVA_HOME }
    if (!(Test-JdkHome $java)) {
        $compiler = Get-Command javac.exe -ErrorAction SilentlyContinue
        if ($compiler) {
            $candidate = Split-Path -Parent (Split-Path -Parent $compiler.Source)
            if (Test-JdkHome $candidate) { $java = $candidate }
        }
    }
    if (!(Test-JdkHome $java)) {
        Install-PortableTool 'https://corretto.aws/downloads/resources/17.0.21.1.2/amazon-corretto-17.0.21.1.2-windows-x64-jdk.zip' 'jdk17.zip' '2C8F079D861A42574718085186DCCD0A15376DD6922F6ABD395B4BE436D780C2'
    }
    $env:JAVA_HOME = $java
    $env:PATH = "$java\bin;$env:PATH"
    $jar = 'target\channel-insights-agent.jar'
    $build = $Rebuild -or $BuildOnly -or !(Test-Path $jar)
    if (!$build) {
        $builtAt = (Get-Item $jar).LastWriteTimeUtc
        $build = [bool](Get-ChildItem -Path 'src','pom.xml' -Recurse -File | Where-Object { $_.LastWriteTimeUtc -gt $builtAt } | Select-Object -First 1)
    }
    if ($build) {
        $maven = Join-Path $kit 'apache-maven-3.9.11\bin\mvn.cmd'
        if (!(Test-Path $maven)) {
            $installed = Get-Command mvn.cmd -ErrorAction SilentlyContinue
            if ($installed) { $maven = $installed.Source }
            else {
                Install-PortableTool 'https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.11/apache-maven-3.9.11-bin.zip' 'maven.zip' '0D7125E8C91097B36EDB990EA5934E6C68B4440EEF4EA96510A0F6815E7EEADB'
            }
        }
        & $maven -B -ntp '-Daether.transport.http.requestTimeout=60000' clean verify
        if ($LASTEXITCODE -ne 0) { throw 'Build failed' }
    }
    if (!$BuildOnly) {
        $extra = @()
        if ($LocalModel) { $extra += '--spring.profiles.active=localqwen' }
        if ($Port) { $extra += "--server.port=$Port" }
        & "$java\bin\java.exe" '-Dfile.encoding=UTF-8' -jar $jar @extra
        if ($LASTEXITCODE -ne 0) { throw 'Application stopped' }
    }
} finally {
    $env:JAVA_HOME = $homeBefore
    $env:PATH = $pathBefore
    Pop-Location
}
