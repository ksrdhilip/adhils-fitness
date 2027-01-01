#!/usr/bin/env bash
# Builds and deploys one revision. Prints unless --execute is given.
#   deployment/deploy.sh [--execute]
#   PAID_TIER_CONFIRMED=true deployment/deploy.sh --execute
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
export PROJECT_ID REGION SERVICE
export PAID_TIER_CONFIRMED="${PAID_TIER_CONFIRMED:-false}"
[[ "$PAID_TIER_CONFIRMED" == true || "$PAID_TIER_CONFIRMED" == false ]] || { echo "PAID_TIER_CONFIRMED must be true or false" >&2; exit 1; }
TAG="${TAG:-$(git rev-parse --short=12 HEAD)}"
[[ "$TAG" =~ ^[a-z0-9-]{1,30}$ ]] || { echo "TAG is not valid" >&2; exit 1; }
if $EXECUTE && [[ -n "$(git status --porcelain -- .)" ]]; then echo "Commit the changes in cloud-ai first, so the tag says what is deployed." >&2; exit 1; fi
export TAG IMAGE="$REGION-docker.pkg.dev/$PROJECT_ID/$REPOSITORY/$SERVICE:$TAG"
G=(gcloud --project "$PROJECT_ID")
RENDERED="$(mktemp -t adhils-ai.XXXXXX)"
trap 'rm -f "$RENDERED"' EXIT
python3 - "$RENDERED" <<'PY'
import os, pathlib, string, sys
template = string.Template(pathlib.Path("deployment/cloud-run.yaml").read_text())
pathlib.Path(sys.argv[1]).write_text(template.substitute(os.environ))
PY
[[ "$PAID_TIER_CONFIRMED" == true ]] || echo "# Note: PAID_TIER_CONFIRMED is false, so the service will answer AI_UNAVAILABLE to every AI request."
run "${G[@]}" builds submit . --tag "$IMAGE"
run "${G[@]}" run services replace "$RENDERED" --region "$REGION"
# Phones can't sign in to Google IAM, so the address is public and every AI route checks a device token.
run "${G[@]}" run services add-iam-policy-binding "$SERVICE" --region "$REGION" --member allUsers --role roles/run.invoker
run "${G[@]}" run services describe "$SERVICE" --region "$REGION" --format 'value(status.url)'
