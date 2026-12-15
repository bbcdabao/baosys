param(
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$Applications
)

$ErrorActionPreference = 'Stop'
$processes = [System.Collections.Generic.List[System.Diagnostics.Process]]::new()
$exitCode = 0
try {
    $rootDir = Split-Path -Parent $PSScriptRoot
    $outDir = Join-Path $rootDir 'out'
    $runDir = Join-Path $rootDir '.run'
    if ($null -eq $Applications -or $Applications.Count -eq 0) {
        if (-not (Test-Path -LiteralPath $outDir -PathType Container)) {
            throw 'Directory out does not exist. Run mvn verify first.'
        }
        $discovered = @(
            Get-ChildItem -LiteralPath $outDir -Filter '*.jar' -File |
                Where-Object { $_.Name -notlike '*-sources.jar' -and $_.Name -notlike '*-javadoc.jar' } |
                Sort-Object -Property @(
                    @{ Expression = {
                        if ($_.Name -ieq 'baosys-manager.jar') { 0 }
                        elseif ($_.Name -inotlike '*-web.jar') { 1 }
                        elseif ($_.Name -ieq 'baosys-manager-web.jar') { 2 }
                        else { 3 }
                    } },
                    @{ Expression = { $_.Name.ToLowerInvariant() } }
                ) |
                ForEach-Object { $_.Name }
        )
        if ($discovered.Count -eq 0) {
            throw 'No runnable JAR files found in out. Run mvn verify first.'
        }
        $Applications = $discovered
    }
    $jars = foreach ($name in $Applications) {
        $path = Join-Path $outDir $name
        if ($name -notlike '*.jar' -or $name -match '[/\\]' -or
            -not (Test-Path -LiteralPath $path -PathType Leaf)) {
            throw "Expected an existing JAR filename in out: $name. Run mvn verify first."
        }
        $path
    }
    $java = (Get-Command java.exe -CommandType Application -ErrorAction Stop).Source
    [IO.Directory]::CreateDirectory($runDir) | Out-Null
    Set-Location -LiteralPath $runDir

    if ([string]::IsNullOrEmpty($env:JWT_JWK_SET_LOCATION)) {
        $keyPath = Join-Path $runDir 'signing-jwks.json'
        $legacyKeyPath = Join-Path $outDir 'signing-jwks.json'
        if (Test-Path -LiteralPath $legacyKeyPath -PathType Leaf) {
            if (-not (Test-Path -LiteralPath $keyPath)) {
                [IO.File]::Copy($legacyKeyPath, $keyPath, $false)
            }
            $legacyKey = [Convert]::ToBase64String([IO.File]::ReadAllBytes($legacyKeyPath))
            if ($legacyKey -cne [Convert]::ToBase64String([IO.File]::ReadAllBytes($keyPath))) {
                throw 'Signing keys in out and .run differ. Select the intended key with JWT_JWK_SET_LOCATION.'
            }
        }
        if (-not (Test-Path -LiteralPath $keyPath)) {
            & $java (Join-Path $PSScriptRoot 'GenerateSigningKey.java') 'signing-jwks.json'
            if ($LASTEXITCODE -ne 0) { throw 'Signing key generation failed.' }
        }
        if (-not (Test-Path -LiteralPath $keyPath -PathType Leaf) -or (Get-Item -LiteralPath $keyPath).Length -eq 0) {
            throw 'Signing key file is missing or empty.'
        }
        $env:JWT_JWK_SET_LOCATION = 'file:./signing-jwks.json'
    }
    if ([string]::IsNullOrEmpty($env:DEFAULT_ADMIN_ENABLED)) { $env:DEFAULT_ADMIN_ENABLED = 'true' }
    if ([string]::IsNullOrEmpty($env:DEFAULT_ADMIN_USERNAME)) { $env:DEFAULT_ADMIN_USERNAME = 'admin' }
    if ([string]::IsNullOrEmpty($env:DEFAULT_ADMIN_PASSWORD)) { $env:DEFAULT_ADMIN_PASSWORD = 'LocalAdmin123!' }

    foreach ($jar in $jars) {
        Write-Host "Starting $([IO.Path]::GetFileName($jar))"
        $startInfo = [System.Diagnostics.ProcessStartInfo]::new()
        $startInfo.FileName = $java
        $startInfo.Arguments = '-jar "' + $jar + '"'
        $startInfo.WorkingDirectory = $runDir
        $startInfo.UseShellExecute = $false
        $startInfo.CreateNoWindow = $true
        $processes.Add([System.Diagnostics.Process]::Start($startInfo))
    }
    Write-Host 'Applications started. Press Ctrl+C to stop all applications.'
    :monitor while ($true) {
        foreach ($process in $processes) {
            if ($process.HasExited) {
                $exitCode = $process.ExitCode
                break monitor
            }
        }
        Start-Sleep -Milliseconds 200
    }
} catch {
    [Console]::Error.WriteLine($_.Exception.Message)
    $exitCode = 1
} finally {
    # Only stop processes created by this invocation, including on Ctrl+C.
    foreach ($process in $processes) {
        if (-not $process.HasExited) {
            Stop-Process -InputObject $process -Force -ErrorAction SilentlyContinue
            $process.WaitForExit()
        }
        $process.Dispose()
    }
}
exit $exitCode
