# Run from any directory after changing Maven dependencies.
# Delegates to the cross-platform Node implementation; forwards flags such as --examples and --offline.
$ErrorActionPreference = 'Stop'
$scriptPath = Join-Path $PSScriptRoot 'check-dependency-isolation.cjs'
& node $scriptPath @args
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}
