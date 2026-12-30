# Tests and builds File Dock, then puts it on the server.
param(
    [string]$Server = "filedock.duckdns.org",
    [string]$Key = "$HOME\.ssh\filedock.pem"
)
$root = Split-Path $PSScriptRoot
$target = "ubuntu@$Server"

function Invoke-Step([string]$Name, [scriptblock]$Step) {
    Write-Host "== $Name"
    & $Step
    if ($LASTEXITCODE -ne 0) { throw "$Name failed" }
}

try {
    Push-Location "$root\frontend"
    try { Invoke-Step "Build the website" { npm run build } } finally { Pop-Location }
    Push-Location "$root\backend\cloudstoragesystem"
    try { Invoke-Step "Test and build the backend" { .\mvnw.cmd -q package } } finally { Pop-Location }

    $jar = @(Get-ChildItem "$root\backend\cloudstoragesystem\target\*.jar")
    if ($jar.Count -ne 1) { throw "Expected one jar file but found $($jar.Count)" }

    Invoke-Step "Prepare the server" { ssh -i $Key $target "rm -rf filedock-upload && mkdir filedock-upload" }
    Invoke-Step "Send the backend" { scp -q -i $Key $jar[0].FullName "${target}:filedock-upload/app.jar" }
    Invoke-Step "Send the website" { scp -q -r -i $Key "$root\frontend\dist" "${target}:filedock-upload/web" }
    Invoke-Step "Start the new version" { ssh -i $Key $target "sudo filedock-install" }
    Write-Host "Done: https://$Server"
} catch {
    Write-Host "Stopped: $_" -ForegroundColor Red
    exit 1
}
