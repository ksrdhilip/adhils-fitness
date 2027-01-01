package com.adhils.fitness.nutrition.database

/**
 * Plain tables only. Search uses its own term index because FTS5 is not present in the SQLite that
 * ships with every supported Android version.
 */
object CatalogSchema {
    const val VERSION = 1

    val statements: List<String> = listOf(
        "CREATE TABLE meta(key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL) WITHOUT ROWID",
        """CREATE TABLE source(id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, version TEXT NOT NULL,
            license TEXT NOT NULL, attribution TEXT NOT NULL, url TEXT NOT NULL) WITHOUT ROWID""",
        """CREATE TABLE food(id INTEGER PRIMARY KEY, uid TEXT NOT NULL UNIQUE, name TEXT NOT NULL, norm TEXT NOT NULL,
            source_id TEXT NOT NULL REFERENCES source(id), record_id TEXT NOT NULL, source_version TEXT NOT NULL,
            basis INTEGER NOT NULL, category TEXT, cuisine TEXT, state INTEGER NOT NULL, preparation TEXT, brand TEXT,
            country TEXT, barcode TEXT, density REAL, quality INTEGER NOT NULL, notes TEXT,
            priority INTEGER NOT NULL DEFAULT 0, term_count INTEGER NOT NULL)""",
        "CREATE INDEX food_norm ON food(norm)",
        "CREATE UNIQUE INDEX food_barcode ON food(barcode) WHERE barcode IS NOT NULL",
        """CREATE TABLE nutrient(food_id INTEGER NOT NULL REFERENCES food(id), code INTEGER NOT NULL,
            amount REAL NOT NULL CHECK(amount >= 0), kind INTEGER NOT NULL, PRIMARY KEY(food_id, code)) WITHOUT ROWID""",
        """CREATE TABLE portion(food_id INTEGER NOT NULL REFERENCES food(id), seq INTEGER NOT NULL, unit TEXT NOT NULL,
            amount REAL NOT NULL CHECK(amount > 0), grams REAL CHECK(grams > 0), ml REAL CHECK(ml > 0), label TEXT NOT NULL,
            estimated INTEGER NOT NULL, CHECK(grams IS NOT NULL OR ml IS NOT NULL), PRIMARY KEY(food_id, seq)) WITHOUT ROWID""",
        """CREATE TABLE component(food_id INTEGER NOT NULL REFERENCES food(id), seq INTEGER NOT NULL, name TEXT NOT NULL,
            grams REAL NOT NULL, food_uid TEXT, PRIMARY KEY(food_id, seq)) WITHOUT ROWID""",
        """CREATE TABLE alias(norm TEXT NOT NULL, food_id INTEGER NOT NULL REFERENCES food(id), text TEXT NOT NULL,
            lang TEXT, translit TEXT, PRIMARY KEY(norm, food_id)) WITHOUT ROWID""",
        "CREATE INDEX alias_translit ON alias(translit) WHERE translit IS NOT NULL",
        "CREATE INDEX alias_food ON alias(food_id)",
        "CREATE TABLE term(term TEXT NOT NULL, food_id INTEGER NOT NULL, PRIMARY KEY(term, food_id)) WITHOUT ROWID",
        "CREATE INDEX term_food ON term(food_id)",
        "CREATE TABLE vocab(term TEXT PRIMARY KEY NOT NULL, weight REAL NOT NULL) WITHOUT ROWID",
    )
}
