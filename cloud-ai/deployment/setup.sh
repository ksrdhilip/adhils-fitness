#!/usr/bin/env bash
# One-time setup: APIs, registry, service account, Firestore and empty secrets. Prints unless --execute is given.
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
ACCOUNT="$SERVICE-run@$PROJECT_ID.iam.gserviceaccount.com"
G=(gcloud --project "$PROJECT_ID")
run "${G[@]}" services enable run.googleapis.com artifactregistry.googleapis.com cloudbuild.googleapis.com secretmanager.googleapis.com firestore.googleapis.com
run "${G[@]}" artifacts repositories create "$REPOSITORY" --repository-format docker --location "$REGION"
run "${G[@]}" artifacts repositories set-cleanup-policies "$REPOSITORY" --location "$REGION" --policy deployment/image-cleanup-policy.json --no-dry-run
run "${G[@]}" iam service-accounts create "$SERVICE-run" --display-name "ADhils AI runtime"
# Reads and writes accounting documents; can't administer the database.
run "${G[@]}" projects add-iam-policy-binding "$PROJECT_ID" --member "serviceAccount:$ACCOUNT" --role roles/datastore.user --condition None
# The default database is the one with a free quota.
run "${G[@]}" firestore databases create --location "$REGION" --type firestore-native
run "${G[@]}" firestore fields ttls update expire_at --collection-group ai_requests --enable-ttl --async
run "${G[@]}" firestore fields ttls update expire_at --collection-group ai_budget_days --enable-ttl --async
for secret in ai-gemini-api-key ai-device-tokens; do
  run "${G[@]}" secrets create "$secret" --replication-policy automatic
  run "${G[@]}" secrets add-iam-policy-binding "$secret" --member "serviceAccount:$ACCOUNT" --role roles/secretmanager.secretAccessor
done
echo "# Next: add the two secret values yourself (docs/DEPLOYMENT.md, step 4)."
