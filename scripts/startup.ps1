param(
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$Applications
)

$ErrorActionPreference = 'Stop'
$managed = [System.Collections.Generic.List[hashtable]]::new()
$runtimeCompose = $null
$exitCode = 0

function Find-Executable {
    param([string[]]$Names)
    foreach ($name in $Names) {
        $cmd = Get-Command $name -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($null -ne $cmd) { return $cmd.Source }
    }
    return $null
}

function Read-DotEnvValue {
    param([string]$FilePath, [string]$Key)
    if (-not (Test-Path -LiteralPath $FilePath -PathType Leaf)) { return $null }
    $prefix = $Key + '='
    foreach ($line in [IO.File]::ReadAllLines($FilePath)) {
        $trimmed = $line.Trim()
        if ([string]::IsNullOrEmpty($trimmed) -or $trimmed.StartsWith('#') -or -not $trimmed.StartsWith($prefix)) {
            continue
        }
        return $trimmed.Substring($prefix.Length).Trim().Trim('"', "'")
    }
    return $null
}

function Test-HttpHealth {
    param([string]$Url)
    $resp = $null
    try {
        $req = [System.Net.HttpWebRequest]::Create($Url)
        $req.Method = 'GET'
        $req.Timeout = 1500
        $req.ReadWriteTimeout = 1500
        $resp = $req.GetResponse()
        return ([int]$resp.StatusCode -ge 200 -and [int]$resp.StatusCode -lt 300)
    } catch {
        return $false
    } finally {
        if ($null -ne $resp) { $resp.Dispose() }
    }
}

function Start-ManagedProcess {
    param(
        [string]$Name,
        [string]$FileName,
        [string]$Arguments,
        [string]$WorkingDirectory,
        [hashtable]$ExtraEnv = @{}
    )
    Write-Host "Starting $Name"
    $psi = [System.Diagnostics.ProcessStartInfo]::new()
    $psi.FileName = $FileName
    $psi.Arguments = $Arguments
    $psi.WorkingDirectory = $WorkingDirectory
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    foreach ($entry in $ExtraEnv.GetEnumerator()) {
        $psi.EnvironmentVariables[$entry.Key] = $entry.Value
    }
    $managed.Add(@{ Name = $Name; Process = [System.Diagnostics.Process]::Start($psi) })
}

function Stop-ProcessTree {
    param([System.Diagnostics.Process]$Process)
    if ($Process.HasExited) { return }
    $taskkill = Find-Executable @('taskkill.exe')
    if ($null -ne $taskkill) {
        $prevEap = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try {
            & $taskkill /PID $Process.Id /T /F *> $null
        } catch {
            # Fallback to Stop-Process below.
        } finally {
            $ErrorActionPreference = $prevEap
        }
    }
    if (-not $Process.HasExited) {
        Stop-Process -InputObject $Process -Force -ErrorAction SilentlyContinue
    }
    $Process.WaitForExit(5000) | Out-Null
}

function Test-DockerDaemon {
    param([string]$DockerExe)
    $proc = $null
    try {
        $psi = [System.Diagnostics.ProcessStartInfo]::new($DockerExe, 'info')
        $psi.UseShellExecute = $false
        $psi.RedirectStandardOutput = $true
        $psi.RedirectStandardError = $true
        $psi.CreateNoWindow = $true
        $proc = [System.Diagnostics.Process]::Start($psi)
        $null = $proc.StandardOutput.ReadToEnd()
        $err = $proc.StandardError.ReadToEnd().Trim()
        $proc.WaitForExit()
        return @{ Available = ($proc.ExitCode -eq 0); Error = $err }
    } catch {
        return @{ Available = $false; Error = $_.Exception.Message }
    } finally {
        if ($null -ne $proc) { $proc.Dispose() }
    }
}

function Ensure-AiRuntime {
    param([string]$RootDir)
    $runtimeDir = Join-Path $RootDir 'baosys-ai-runtime'
    if (-not (Test-Path -LiteralPath $runtimeDir -PathType Container)) { return }

    # 单一端口真相源：默认本地 5050，若显式配了 AI_RUNTIME_BASE_URL 则以 URL 端口为准。
    $port = if ([string]::IsNullOrEmpty($env:AI_RUNTIME_PORT)) { 5050 } else { [int]$env:AI_RUNTIME_PORT }
    if ([string]::IsNullOrEmpty($env:AI_RUNTIME_BASE_URL)) {
        $env:AI_RUNTIME_BASE_URL = "http://127.0.0.1:$port"
    }
    $uri = [Uri]$env:AI_RUNTIME_BASE_URL
    $port = $uri.Port
    $env:AI_RUNTIME_PORT = "$port"

    if ([string]::IsNullOrEmpty($env:AI_RUNTIME_INTERNAL_TOKEN)) {
        $dotEnvToken = Read-DotEnvValue -FilePath (Join-Path $runtimeDir '.env') -Key 'AI_RUNTIME_INTERNAL_TOKEN'
        $env:AI_RUNTIME_INTERNAL_TOKEN = if ([string]::IsNullOrEmpty($dotEnvToken)) {
            'baosys-local-dev-runtime-token'
        } else {
            $dotEnvToken
        }
    }

    if (Test-HttpHealth -Url ($env:AI_RUNTIME_BASE_URL.TrimEnd('/') + '/health')) {
        Write-Host "Reusing running baosys-ai-runtime at $($env:AI_RUNTIME_BASE_URL)"
        return
    }
    if ($uri.Host -notin @('127.0.0.1', 'localhost')) {
        Write-Warning "baosys-ai-runtime points to remote host $($env:AI_RUNTIME_BASE_URL) and is not reachable; skipping local auto-start."
        return
    }

    $localEnv = @{}
    if ([string]::IsNullOrEmpty($env:AI_RUNTIME_JAVA_CALLBACK_URL)) {
        $localEnv['AI_RUNTIME_JAVA_CALLBACK_URL'] = 'http://127.0.0.1:9092/baosys-ai'
    }
    if ([string]::IsNullOrEmpty($env:AI_RUNTIME_ALLOW_INSECURE_DEV)) {
        $localEnv['AI_RUNTIME_ALLOW_INSECURE_DEV'] = 'true'
    }

    $venvPython = Join-Path $runtimeDir '.venv\Scripts\python.exe'
    if (Test-Path -LiteralPath $venvPython -PathType Leaf) {
        Start-ManagedProcess -Name "baosys-ai-runtime (.venv :$port)" -FileName $venvPython `
            -Arguments "-m uvicorn app.main:app --host 127.0.0.1 --port $port" `
            -WorkingDirectory $runtimeDir -ExtraEnv $localEnv
        return
    }

    $uvExe = Find-Executable @('uv.exe', 'uv')
    if ($null -ne $uvExe) {
        Start-ManagedProcess -Name "baosys-ai-runtime (uv :$port)" -FileName $uvExe `
            -Arguments "run uvicorn app.main:app --host 127.0.0.1 --port $port" `
            -WorkingDirectory $runtimeDir -ExtraEnv $localEnv
        return
    }

    $dockerExe = Find-Executable @('docker.exe', 'docker')
    $composeFile = Join-Path $runtimeDir 'docker-compose.local.yml'
    if ($null -ne $dockerExe -and (Test-Path -LiteralPath $composeFile -PathType Leaf)) {
        $probe = Test-DockerDaemon -DockerExe $dockerExe
        if ($probe.Available) {
            Write-Host "Starting baosys-ai-runtime (docker compose :$port)"
            $prevEap = $ErrorActionPreference
            $ErrorActionPreference = 'Continue'
            try {
                & $dockerExe compose -f $composeFile up -d
                $composeExit = $LASTEXITCODE
            } finally {
                $ErrorActionPreference = $prevEap
            }
            if ($composeExit -ne 0) {
                throw 'Failed to start baosys-ai-runtime via docker compose.'
            }
            $script:runtimeCompose = @{ Docker = $dockerExe; File = $composeFile }
            return
        }
        $detail = if ([string]::IsNullOrEmpty($probe.Error)) { '' } else { " ($($probe.Error))" }
        Write-Warning "baosys-ai-runtime was not started automatically: Docker daemon unavailable$detail and neither .venv nor uv was found."
        return
    }

    Write-Warning 'baosys-ai-runtime was not started automatically (neither .venv, uv, nor Docker was found). Start it manually before using AI chat/RAG/workflows.'
}

try {
    $rootDir = Split-Path -Parent $PSScriptRoot
    $outDir = Join-Path $rootDir 'out'
    $runDir = Join-Path $rootDir '.run'

    if ($null -eq $Applications -or $Applications.Count -eq 0) {
        if (-not (Test-Path -LiteralPath $outDir -PathType Container)) {
            throw 'Directory out does not exist. Run mvn verify first.'
        }
        $Applications = @(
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
        if ($Applications.Count -eq 0) {
            throw 'No runnable JAR files found in out. Run mvn verify first.'
        }
    }

    $jars = foreach ($name in $Applications) {
        $path = Join-Path $outDir $name
        if ($name -notlike '*.jar' -or $name -match '[/\\]' -or -not (Test-Path -LiteralPath $path -PathType Leaf)) {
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

    if ($jars | Where-Object { [IO.Path]::GetFileName($_) -ieq 'baosys-ai.jar' }) {
        Ensure-AiRuntime -RootDir $rootDir
    }

    foreach ($jar in $jars) {
        Start-ManagedProcess -Name ([IO.Path]::GetFileName($jar)) -FileName $java `
            -Arguments ('-jar "' + $jar + '"') -WorkingDirectory $runDir
    }
    Write-Host 'Applications started. Press Ctrl+C to stop all applications.'

    :monitor while ($true) {
        foreach ($item in $managed) {
            if ($item.Process.HasExited) {
                $exitCode = $item.Process.ExitCode
                if ($exitCode -ne 0) {
                    [Console]::Error.WriteLine("$($item.Name) exited with code $exitCode; stopping all applications.")
                }
                break monitor
            }
        }
        Start-Sleep -Milliseconds 200
    }
} catch {
    [Console]::Error.WriteLine($_.Exception.Message)
    $exitCode = 1
} finally {
    # 仅终止本次启动拉起的进程树与 Docker 容器（含 Ctrl+C 退出）。
    foreach ($item in $managed) {
        Stop-ProcessTree -Process $item.Process
        $item.Process.Dispose()
    }
    if ($null -ne $runtimeCompose) {
        Write-Host 'Stopping baosys-ai-runtime container...'
        $prevEap = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try {
            & $runtimeCompose.Docker compose -f $runtimeCompose.File stop *> $null
        } catch {
            # Ignore cleanup errors on exit.
        } finally {
            $ErrorActionPreference = $prevEap
        }
    }
}
exit $exitCode
