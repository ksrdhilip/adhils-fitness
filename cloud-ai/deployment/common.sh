# Shared by the scripts here. Without --execute every command is only printed.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
EXECUTE=false
ARGS=()
for a in "$@"; do if [[ "$a" == "--execute" ]]; then EXECUTE=true; else ARGS+=("$a"); fi; done
CONFIG=deployment/config.env
[[ -f "$CONFIG" ]] || CONFIG=deployment/config.env.example
# shellcheck disable=SC1090
source "$CONFIG"
[[ "$PROJECT_ID" =~ ^[a-z][a-z0-9-]{4,28}[a-z0-9]$ && "$REGION" =~ ^[a-z0-9-]+$ && "$SERVICE" =~ ^[a-z][a-z0-9-]{0,30}$ && "$REPOSITORY" =~ ^[a-z][a-z0-9-]{0,40}$ ]] || { echo "Check $CONFIG" >&2; exit 1; }
if $EXECUTE; then
  [[ "$PROJECT_ID" != "your-project-id" ]] || { echo "Fill in deployment/config.env first." >&2; exit 1; }
  read -r -p "This changes the Google Cloud project '$PROJECT_ID' and can cost money. Type the project ID to continue: " typed
  [[ "$typed" == "$PROJECT_ID" ]] || { echo "Stopped."; exit 1; }
else
  echo "# Preview only. Nothing is run. Add --execute to run these commands."
fi
run() { printf '+ '; printf '%q ' "$@"; echo; if $EXECUTE; then "$@"; fi; }
