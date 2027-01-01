"""Record sync with optimistic revisions. Nothing is overwritten unless the app names the revision it replaces."""

import json
import re
import uuid
from typing import List

from .photo_store import open_text, seal_text

# Every record kind this server stores. The app reads this list from /health. "profile" is the only kind with a single record.
SYNC_KINDS = ("profile", "session", "routine", "measurement", "checkin", "symptom", "food", "water", "sleep", "habit", "myfood", "portion")
KEY_RE = re.compile(rf"^(profile|(?:{'|'.join(k for k in SYNC_KINDS if k != 'profile')}):[A-Za-z0-9_.:+-]{{1,120}})$")
HASH_RE = re.compile(r"^[0-9a-f]{64}$")
PAGE = 50
MAX_PAYLOAD = 512 * 1024


def create_tables(conn) -> None:
    conn.execute("CREATE TABLE IF NOT EXISTS backend_meta (name TEXT PRIMARY KEY, value TEXT NOT NULL)")
    conn.execute("INSERT OR IGNORE INTO backend_meta (name, value) VALUES ('server_id', ?)", (uuid.uuid4().hex,))
    conn.execute("""
        CREATE TABLE IF NOT EXISTS sync_records (
            user_id TEXT NOT NULL, key TEXT NOT NULL, rev INTEGER NOT NULL, hash TEXT NOT NULL,
            deleted INTEGER NOT NULL DEFAULT 0, payload BLOB, seq INTEGER NOT NULL,
            updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
            PRIMARY KEY (user_id, key), FOREIGN KEY(user_id) REFERENCES users(id))
    """)
    conn.execute("CREATE INDEX IF NOT EXISTS sync_records_seq ON sync_records (user_id, seq)")
    # Answers only, never photos. A repeated request gets the same answer without a second analysis.
    conn.execute("""
        CREATE TABLE IF NOT EXISTS food_estimates (
            user_id TEXT NOT NULL, request_id TEXT NOT NULL, answer BLOB NOT NULL, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
            PRIMARY KEY (user_id, request_id), FOREIGN KEY(user_id) REFERENCES users(id))
    """)
    # Every replaced version is kept, so a wrong choice in a conflict can still be recovered by hand.
    conn.execute("""
        CREATE TABLE IF NOT EXISTS sync_history (
            user_id TEXT NOT NULL, key TEXT NOT NULL, rev INTEGER NOT NULL, deleted INTEGER NOT NULL, payload BLOB,
            replaced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, PRIMARY KEY (user_id, key, rev),
            FOREIGN KEY(user_id) REFERENCES users(id))
    """)


def server_id(conn) -> str:
    return conn.execute("SELECT value FROM backend_meta WHERE name = 'server_id'").fetchone()["value"]


def _context(user_id: str, key: str) -> str:
    return f"sync|{user_id}|{key}"


def _payload(row, user_id: str):
    return None if row["payload"] is None else open_text(row["payload"], _context(user_id, row["key"]))


def top(conn, user_id: str) -> int:
    return conn.execute("SELECT COALESCE(MAX(seq), 0) AS top FROM sync_records WHERE user_id = ?", (user_id,)).fetchone()["top"]


def push(conn, user_id: str, changes: List[dict]) -> List[dict]:
    results = []
    conn.execute("BEGIN IMMEDIATE")
    try:
        seq = top(conn, user_id)
        for change in changes:
            key, deleted, digest = change["key"], bool(change["deleted"]), change["hash"]
            row = conn.execute("SELECT * FROM sync_records WHERE user_id = ? AND key = ?", (user_id, key)).fetchone()
            same = row is not None and bool(row["deleted"]) == deleted and (deleted or row["hash"] == digest)
            if same or (row is None and deleted):
                # A repeat of something already stored, for example after a lost reply.
                results.append({"key": key, "status": "applied", "rev": row["rev"] if row else 0})
                continue
            if (row["rev"] if row else 0) != change["base_rev"]:
                results.append({"key": key, "status": "conflict", "rev": row["rev"] if row else 0, "hash": row["hash"] if row else "",
                                "deleted": bool(row["deleted"]) if row else True, "payload": _payload(row, user_id) if row else None})
                continue
            if row is not None:
                conn.execute("INSERT OR REPLACE INTO sync_history (user_id, key, rev, deleted, payload) VALUES (?, ?, ?, ?, ?)",
                             (user_id, key, row["rev"], row["deleted"], row["payload"]))
            seq += 1
            rev = change["base_rev"] + 1
            blob = None if deleted else seal_text(change["payload"], _context(user_id, key))
            conn.execute("""INSERT INTO sync_records (user_id, key, rev, hash, deleted, payload, seq) VALUES (?, ?, ?, ?, ?, ?, ?)
                            ON CONFLICT(user_id, key) DO UPDATE SET rev = excluded.rev, hash = excluded.hash, deleted = excluded.deleted,
                            payload = excluded.payload, seq = excluded.seq, updated_at = CURRENT_TIMESTAMP""",
                         (user_id, key, rev, digest, int(deleted), blob, seq))
            results.append({"key": key, "status": "applied", "rev": rev})
        conn.commit()
    except BaseException:
        conn.rollback()
        raise
    return results


def pull(conn, user_id: str, cursor: int) -> dict:
    rows = conn.execute("SELECT * FROM sync_records WHERE user_id = ? AND seq > ? ORDER BY seq LIMIT ?", (user_id, cursor, PAGE + 1)).fetchall()
    page = rows[:PAGE]
    return {
        "records": [{"key": r["key"], "rev": r["rev"], "hash": r["hash"], "deleted": bool(r["deleted"]), "payload": _payload(r, user_id)} for r in page],
        "cursor": page[-1]["seq"] if page else cursor,
        "more": len(rows) > PAGE,
        # Lets the app notice a database restored from an older copy.
        "top": top(conn, user_id),
    }


def check_change(change: dict) -> None:
    if not KEY_RE.fullmatch(change["key"]):
        raise ValueError("Unsupported record")
    if change["deleted"]:
        return
    if not HASH_RE.fullmatch(change["hash"]) or not change["payload"] or len(change["payload"].encode("utf-8")) > MAX_PAYLOAD:
        raise ValueError("Invalid record")
    if not isinstance(json.loads(change["payload"]), dict):
        raise ValueError("Invalid record")
