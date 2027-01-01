#!/usr/bin/env bash
# Lists revisions, or sends all traffic to an earlier one. Prints unless --execute is given.
#   deployment/rollback.sh
#   deployment/rollback.sh adhils-ai-0123456789ab --execute
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
G=(gcloud --project "$PROJECT_ID")
if [[ ${#ARGS[@]} -eq 0 ]]; then
  run "${G[@]}" run revisions list --service "$SERVICE" --region "$REGION" --limit 5
else
  [[ "${ARGS[0]}" =~ ^[a-z][a-z0-9-]{1,62}$ ]] || { echo "Not a revision name" >&2; exit 1; }
  # Spending is in Firestore, so an older revision continues with the same budget.
  run "${G[@]}" run services update-traffic "$SERVICE" --region "$REGION" --to-revisions "${ARGS[0]}=100"
fi
