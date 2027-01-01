package com.adhils.fitness.nutrition.database

import app.cash.sqldelight.db.SqlDriver
import kotlinx.serialization.Serializable

/** Published next to each downloadable pack. [license] decides whether packs may be merged: see DATA_LICENSING.md. */
@Serializable
data class PackManifest(
    val packId: String,
    val version: String,
    val title: String,
    val fileName: String,
    val sha256: String,
    val sizeBytes: Long,
    val foodCount: Long,
    val schemaVersion: Int,
    val license: String,
    val attribution: String,
)

/** File access supplied by the host. Download to [PackManifest.fileName] and never reuse a name. */
interface PackFiles {
    fun read(fileName: String): ByteArray
    fun open(fileName: String): SqlDriver
}

data class InstalledPack(val packId: String, val version: String, val fileName: String, val active: Boolean)

/**
 * Packs are whole read-only SQLite files. Installing verifies the new file first and then moves one
 * pointer. File names contain the version, so a download never overwrites a working file, a broken download never replaces a working pack and the previous file stays for rollback.
 */
class PackRegistry(registryDriver: SqlDriver, private val files: PackFiles) {
    private val sql = Sql(registryDriver)

    init {
        sql.exec("""CREATE TABLE IF NOT EXISTS pack(pack_id TEXT NOT NULL, version TEXT NOT NULL, file_name TEXT NOT NULL,
            active INTEGER NOT NULL, installed_at INTEGER NOT NULL, PRIMARY KEY(pack_id, version))""")
    }

    fun install(manifest: PackManifest, nowMillis: Long) {
        check(manifest.schemaVersion == CatalogSchema.VERSION) { "Pack needs a newer app version" }
        check(manifest.version in manifest.fileName) { "A pack file name must contain its version" }
        check(installed().none { it.fileName == manifest.fileName && (it.packId != manifest.packId || it.version != manifest.version) }) { "This file name belongs to another pack" }
        val bytes = files.read(manifest.fileName)
        check(bytes.size.toLong() == manifest.sizeBytes) { "Pack download is incomplete" }
        check(Sha256.hex(bytes) == manifest.sha256.lowercase()) { "Pack file is damaged" }
        val driver = files.open(manifest.fileName)
        try {
            val problems = CatalogWriter(driver).problems()
            check(problems.isEmpty()) { "Pack failed validation: ${problems.first().message}" }
            val catalog = SqlFoodCatalog(driver)
            check(catalog.meta("catalog_id") == manifest.packId && catalog.meta("catalog_version") == manifest.version) { "Pack does not match its manifest" }
            check(catalog.foodCount() == manifest.foodCount) { "Pack does not match its manifest" }
        } finally {
            driver.close()
        }
        sql.transaction {
            // Install order must survive a clock that was set back.
            val order = maxOf(nowMillis, sql.count("SELECT COALESCE(MAX(installed_at), 0) FROM pack") + 1)
            sql.exec("UPDATE pack SET active = 0 WHERE pack_id = ?", manifest.packId)
            sql.exec("INSERT OR REPLACE INTO pack VALUES(?,?,?,1,?)", manifest.packId, manifest.version, manifest.fileName, order)
        }
    }

    /** Returns false when there is no earlier version to return to. */
    fun rollback(packId: String): Boolean = sql.transaction {
        val current = sql.one("SELECT installed_at FROM pack WHERE pack_id = ? AND active = 1", packId) { it.getLong(0)!! } ?: return@transaction false
        val previous = sql.one("SELECT version FROM pack WHERE pack_id = ? AND active = 0 AND installed_at <= ? ORDER BY installed_at DESC LIMIT 1",
            packId, current) { it.getString(0)!! } ?: return@transaction false
        sql.exec("DELETE FROM pack WHERE pack_id = ? AND active = 1", packId)
        sql.exec("UPDATE pack SET active = 1 WHERE pack_id = ? AND version = ?", packId, previous)
        true
    }

    fun uninstall(packId: String) = sql.exec("DELETE FROM pack WHERE pack_id = ?", packId)

    fun installed(): List<InstalledPack> = sql.query("SELECT pack_id, version, file_name, active FROM pack ORDER BY pack_id, installed_at") {
        InstalledPack(it.getString(0)!!, it.getString(1)!!, it.getString(2)!!, it.getLong(3) == 1L)
    }

    /** The bundled catalogue first, then every active pack. */
    fun openAll(core: FoodCatalog): FoodCatalog =
        CompositeCatalog(listOf(core) + installed().filter { it.active }.map { SqlFoodCatalog(files.open(it.fileName)) })
}

/** FIPS 180-4, so pack checks behave the same on Android and iOS without platform code. */
object Sha256 {
    private val k: IntArray
    private val h0: IntArray

    init {
        k = ("428a2f98 71374491 b5c0fbcf e9b5dba5 3956c25b 59f111f1 923f82a4 ab1c5ed5 d807aa98 12835b01 243185be 550c7dc3 " +
            "72be5d74 80deb1fe 9bdc06a7 c19bf174 e49b69c1 efbe4786 0fc19dc6 240ca1cc 2de92c6f 4a7484aa 5cb0a9dc 76f988da " +
            "983e5152 a831c66d b00327c8 bf597fc7 c6e00bf3 d5a79147 06ca6351 14292967 27b70a85 2e1b2138 4d2c6dfc 53380d13 " +
            "650a7354 766a0abb 81c2c92e 92722c85 a2bfe8a1 a81a664b c24b8b70 c76c51a3 d192e819 d6990624 f40e3585 106aa070 " +
            "19a4c116 1e376c08 2748774c 34b0bcb5 391c0cb3 4ed8aa4a 5b9cca4f 682e6ff3 748f82ee 78a5636f 84c87814 8cc70208 " +
            "90befffa a4506ceb bef9a3f7 c67178f2").split(' ').map { it.toUInt(16).toInt() }.toIntArray()
        h0 = "6a09e667 bb67ae85 3c6ef372 a54ff53a 510e527f 9b05688c 1f83d9ab 5be0cd19".split(' ').map { it.toUInt(16).toInt() }.toIntArray()
    }

    fun hex(data: ByteArray): String {
        val h = h0.copyOf()
        val w = IntArray(64)
        val full = data.size / 64
        for (i in 0 until full) block(data, i * 64, h, w)
        val rest = data.size - full * 64
        val tail = ByteArray(if (rest < 56) 64 else 128)
        data.copyInto(tail, 0, full * 64, data.size)
        tail[rest] = 0x80.toByte()
        val bits = data.size.toLong() * 8
        for (i in 0 until 8) tail[tail.size - 1 - i] = (bits ushr (8 * i)).toByte()
        for (i in 0 until tail.size / 64) block(tail, i * 64, h, w)
        return h.joinToString("") { it.toUInt().toString(16).padStart(8, '0') }
    }

    private fun block(d: ByteArray, at: Int, h: IntArray, w: IntArray) {
        for (i in 0 until 16) {
            val j = at + i * 4
            w[i] = (d[j].toInt() and 255 shl 24) or (d[j + 1].toInt() and 255 shl 16) or (d[j + 2].toInt() and 255 shl 8) or (d[j + 3].toInt() and 255)
        }
        for (i in 16 until 64) {
            val a = w[i - 15]; val b = w[i - 2]
            w[i] = w[i - 16] + (a.rotateRight(7) xor a.rotateRight(18) xor (a ushr 3)) + w[i - 7] + (b.rotateRight(17) xor b.rotateRight(19) xor (b ushr 10))
        }
        var a = h[0]; var b = h[1]; var c = h[2]; var dd = h[3]; var e = h[4]; var f = h[5]; var g = h[6]; var hh = h[7]
        for (i in 0 until 64) {
            val t1 = hh + (e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)) + ((e and f) xor (e.inv() and g)) + k[i] + w[i]
            val t2 = (a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)) + ((a and b) xor (a and c) xor (b and c))
            hh = g; g = f; f = e; e = dd + t1; dd = c; c = b; b = a; a = t1 + t2
        }
        h[0] += a; h[1] += b; h[2] += c; h[3] += dd; h[4] += e; h[5] += f; h[6] += g; h[7] += hh
    }
}
