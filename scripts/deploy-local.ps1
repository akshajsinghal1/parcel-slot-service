# Builds the image and deploys the whole stack to Docker Desktop's Kubernetes.
# Usage (from the repo root):  ./scripts/deploy-local.ps1
$ErrorActionPreference = 'Stop'

$envFile = Join-Path $PSScriptRoot '..\.env'
if (-not (Test-Path $envFile)) { throw 'Missing .env: copy .env.example to .env and set MSSQL_SA_PASSWORD.' }
$password = (Get-Content $envFile | Where-Object { $_ -match '^MSSQL_SA_PASSWORD=' }) -replace '^MSSQL_SA_PASSWORD=', ''
if (-not $password) { throw 'MSSQL_SA_PASSWORD is empty in .env' }

docker build -t parcel-slot-service:local (Join-Path $PSScriptRoot '..')

kubectl create namespace parcel-slots --dry-run=client -o yaml | kubectl apply -f -
kubectl -n parcel-slots create secret generic parcel-slots-db --from-literal=DB_PASSWORD=$password `
    --dry-run=client -o yaml | kubectl apply -f -

kubectl apply -k (Join-Path $PSScriptRoot '..\k8s\overlays\local')
kubectl -n parcel-slots rollout restart deployment/parcel-slot-service
kubectl -n parcel-slots rollout status statefulset/mssql --timeout=5m
kubectl -n parcel-slots rollout status deployment/parcel-slot-service --timeout=10m

Write-Host ''
Write-Host 'Deployed. Reach the service with:'
Write-Host '  kubectl -n parcel-slots port-forward service/parcel-slot-service 8080:80'
