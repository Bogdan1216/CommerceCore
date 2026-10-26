$ErrorActionPreference = 'Stop'
$repositoryRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$keyDirectory = Join-Path $repositoryRoot '.local/secrets/identity'

if ((Test-Path (Join-Path $keyDirectory 'private.pem')) -or (Test-Path (Join-Path $keyDirectory 'public.pem'))) {
    throw 'Identity key files already exist. Refusing to replace signing material.'
}
New-Item -ItemType Directory -Path $keyDirectory -Force | Out-Null

# The runtime image already includes OpenSSL. Only the generated key files are mounted.
docker run --rm --network none --user 0:0 --entrypoint /bin/sh `
    --mount "type=bind,source=$keyDirectory,target=/keys" `
    eclipse-temurin:21.0.12.1_1-jre-jammy@sha256:affcab5356e1270ac35d2361ee83135af2f03e8d580eca78a6d5d6fdbf048db0 `
    -ec 'umask 077; openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -out /keys/private.pem; openssl pkey -in /keys/private.pem -pubout -out /keys/public.pem; chown 10001:10001 /keys/private.pem /keys/public.pem; chmod 0400 /keys/private.pem; chmod 0444 /keys/public.pem'
if ($LASTEXITCODE -ne 0) {
    throw 'Identity key generation failed. Inspect the error before retrying; existing files are never overwritten.'
}
Write-Output 'Local Identity keys created. Keep them private and retain them across container restarts.'
