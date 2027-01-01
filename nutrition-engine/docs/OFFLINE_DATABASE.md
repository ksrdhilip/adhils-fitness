# Offline database

Nothing in this module uses the network. Matching, portions, recipes, totals and personalization work with no internet, Gemini, home server or Cloud Run.

## Levels

1. **Bundled:** `nutrition-core.db`, shipped with the app.
2. **Optional packs:** the extended and restaurant packs, installed by `PackRegistry`. Hosting them is not set up.
3. **Online lookup:** the host sends the request from an `OnlineFoodProvider`, and the provider reads the answer. Store results with `CatalogWriter.upsert` in a separate cache database per source.

## Sizes

| File | On disk | Compressed |
|---|---|---|
| core | 10.6 MiB | 3.6 MiB |
| extended | 4.0 MiB | 1.3 MiB |
| restaurants | 0.5 MiB | 0.2 MiB |

The databases are not in Git. Run `tools/build-catalog.sh` to create them. It downloads about 13 MB from USDA, checks each file against a pinned SHA-256, and needs about 110 MB of working space.

## Updates

- **Whole pack:** `PackRegistry.install` checks size, SHA-256, schema, integrity and record count, then moves one pointer. A failure leaves the old pack active. File names contain the version, and a name must never be reused, because rollback needs the old file. `rollback` returns to the previous version.
- **Incremental:** `CatalogWriter.applyDelta` runs in one transaction. It refuses a delta made for another version, and any bad record undoes the whole update.

Open a new `SqlFoodCatalog` after an update.

Diary entries, recipes and saved meals hold their own numbers, so an update cannot change them.
