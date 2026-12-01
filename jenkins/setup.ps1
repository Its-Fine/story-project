[CmdletBinding()]
param(
    [switch]$Rebuild
)

$ErrorActionPreference = 'Stop'
$environmentFile = Join-Path $PSScriptRoot '.env'
$composeFile = Join-Path $PSScriptRoot 'docker-compose.yml'
$privateKeyFile = Join-Path $PSScriptRoot 'agent_id_ed25519'
$publicKeyFile = "$privateKeyFile.pub"
$hostPrivateKeyFile = Join-Path $PSScriptRoot 'agent_host_ed25519_key'
$hostPublicKeyFile = "$hostPrivateKeyFile.pub"
$knownHostsDirectory = Join-Path $PSScriptRoot 'agent_known_hosts'
$knownHostsFile = Join-Path $knownHostsDirectory 'known_hosts'
$storyEnvironmentFile = Join-Path (Split-Path $PSScriptRoot -Parent) 'Story-Data\.env'

function Set-DotEnvValue {
    param(
        [Parameter(Mandatory)] [string]$Name,
        [Parameter(Mandatory)] [string]$Value
    )

    $lines = if (Test-Path -LiteralPath $environmentFile) {
        @(Get-Content -LiteralPath $environmentFile)
    } else {
        @()
    }
    $prefix = "$Name="
    $updated = $false
    for ($index = 0; $index -lt $lines.Count; $index++) {
        if ($lines[$index].StartsWith($prefix, [StringComparison]::Ordinal)) {
            $lines[$index] = "$prefix$Value"
            $updated = $true
            break
        }
    }
    if (-not $updated) {
        $lines += "$prefix$Value"
    }
    $lines | Set-Content -LiteralPath $environmentFile -Encoding utf8
}

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    throw 'Docker CLI is not available. Start Docker Desktop and try again.'
}

docker info *> $null
if ($LASTEXITCODE -ne 0) {
    throw 'Docker is not running. Start Docker Desktop and try again.'
}

if (-not (Test-Path -LiteralPath $storyEnvironmentFile)) {
    throw 'Story-Data/.env is missing. Run .\Story-Data\tools\storyctl.ps1 init-env first.'
}

if (-not (Test-Path -LiteralPath $environmentFile)) {
    $bytes = New-Object byte[] 32
    $generator = [Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $generator.GetBytes($bytes)
    } finally {
        $generator.Dispose()
    }
    $password = [Convert]::ToBase64String($bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_')
    @(
        'JENKINS_ADMIN_ID=admin'
        "JENKINS_ADMIN_PASSWORD=$password"
        'JENKINS_URL=http://localhost:8081/'
    ) | Set-Content -LiteralPath $environmentFile -Encoding utf8
    Write-Host 'Created jenkins/.env with a random local administrator password.'
}

$sshKeygen = Get-Command ssh-keygen -ErrorAction SilentlyContinue
if (-not $sshKeygen) {
    throw 'OpenSSH ssh-keygen is not available. Enable the Windows OpenSSH Client feature.'
}

if (-not (Test-Path -LiteralPath $privateKeyFile)) {
    $agentKeyArguments = @('-q', '-t', 'ed25519', '-N', '""', '-C', 'story-jenkins-agent', '-f', $privateKeyFile)
    & $sshKeygen.Source @agentKeyArguments
    if ($LASTEXITCODE -ne 0) {
        throw "Could not create the Jenkins agent key (exit code $LASTEXITCODE)."
    }
    Write-Host 'Created the local Jenkins agent SSH key.'
}

if (-not (Test-Path -LiteralPath $publicKeyFile)) {
    $agentPublicKeyArguments = @('-y', '-f', $privateKeyFile)
    & $sshKeygen.Source @agentPublicKeyArguments |
        Set-Content -LiteralPath $publicKeyFile -Encoding ascii
    if ($LASTEXITCODE -ne 0) {
        throw "Could not restore the Jenkins agent public key (exit code $LASTEXITCODE)."
    }
}

if (-not (Test-Path -LiteralPath $hostPrivateKeyFile)) {
    $hostKeyArguments = @('-q', '-t', 'ed25519', '-N', '""', '-C', 'story-jenkins-agent-host', '-f', $hostPrivateKeyFile)
    & $sshKeygen.Source @hostKeyArguments
    if ($LASTEXITCODE -ne 0) {
        throw "Could not create the Jenkins agent host key (exit code $LASTEXITCODE)."
    }
    Write-Host 'Created the pinned SSH host key for the Jenkins agent.'
}

if (-not (Test-Path -LiteralPath $hostPublicKeyFile)) {
    $hostPublicKeyArguments = @('-y', '-f', $hostPrivateKeyFile)
    & $sshKeygen.Source @hostPublicKeyArguments |
        Set-Content -LiteralPath $hostPublicKeyFile -Encoding ascii
    if ($LASTEXITCODE -ne 0) {
        throw "Could not restore the Jenkins agent host public key (exit code $LASTEXITCODE)."
    }
}

$publicKey = (Get-Content -LiteralPath $publicKeyFile -Raw).Trim()
Set-DotEnvValue -Name 'JENKINS_AGENT_SSH_PUBKEY' -Value $publicKey

$hostKeyParts = ((Get-Content -LiteralPath $hostPublicKeyFile -Raw).Trim() -split '\s+')
if ($hostKeyParts.Count -lt 2) {
    throw 'The generated agent host public key is invalid.'
}
New-Item -ItemType Directory -Path $knownHostsDirectory -Force | Out-Null
"agent $($hostKeyParts[0]) $($hostKeyParts[1])" |
    Set-Content -LiteralPath $knownHostsFile -Encoding ascii

$arguments = @(
    'compose', '--file', $composeFile, '--env-file', $environmentFile,
    'up', '--detach', '--build'
)
if (-not $Rebuild) {
    $arguments += @('--pull', 'missing')
}

& docker @arguments
if ($LASTEXITCODE -ne 0) {
    throw "Jenkins startup failed with exit code $LASTEXITCODE."
}

Write-Host 'Jenkins controller is starting at http://localhost:8081/'
Write-Host 'Username: admin'
Write-Host 'The password is stored locally in jenkins/.env and is ignored by Git.'
Write-Host 'The isolated story-docker agent is configured automatically.'
