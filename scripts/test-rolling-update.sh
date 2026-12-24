#!/usr/bin/env bash
# Replaces every copy of the app under traffic and fails if a request gets lost.
# Needs the stack from k8s/overlays/ci in the current cluster.
set -euo pipefail
cd "$(dirname "$0")/.."
k() { kubectl -n parcel-slots "$@"; }

k delete pod rolling-update --ignore-not-found
k run rolling-update --restart=Never --image=grafana/k6:2.3.0 \
  --env=BASE_URL=http://parcel-slot-service --env=DURATION="${DURATION:-2m}" \
  --env=SCRIPT="$(cat load/rolling-update.js)" --command -- sh -c 'printf %s "$SCRIPT" | k6 run --quiet -'
k wait --for=condition=Ready pod/rolling-update --timeout=3m

old=$(k get pods -l app.kubernetes.io/name=parcel-slot-service -o name)
k rollout restart deployment/parcel-slot-service
k rollout status deployment/parcel-slot-service --timeout=5m
k wait --for=delete $old --timeout=1m
traffic=$(k get pod rolling-update -o jsonpath='{.status.phase}')

k logs -f rolling-update
if [ "$traffic" != Running ]; then
  echo "Failed: the traffic ended before the last old copy was gone"
  exit 1
fi
if ! k wait --for=jsonpath='{.status.phase}'=Succeeded pod/rolling-update --timeout=15s; then
  echo "Failed: some requests got lost, see above"
  exit 1
fi
