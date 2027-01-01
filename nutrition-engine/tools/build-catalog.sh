#!/bin/sh
# Rebuilds datasets/dist from pinned USDA files. Usage: tools/build-catalog.sh [version]
set -eu
cd "$(dirname "$0")/.."
GRADLE="${GRADLE:-gradle}"
python3 tools/import/fetch_usda.py
"$GRADLE" --console=plain -q :database-builder:run --args="$PWD ${1:-1.0.0}"
# The app ships this copy. After a change, update FOOD_DATABASE_ID in shared/.../FoodDatabase.kt as well; a test compares them.
mkdir -p datasets/bundled
cp datasets/dist/nutrition-core.db datasets/bundled/nutrition-core.db
