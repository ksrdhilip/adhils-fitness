import os
import sqlite3
import json
from datetime import datetime
from typing import Optional, List, Dict, Any

DB_PATH = os.path.join(os.path.dirname(__file__), "adhils_fitness.db")

def get_connection():
    if not os.path.exists(DB_PATH):
        fd = os.open(DB_PATH, os.O_CREAT | os.O_WRONLY, 0o600)
        os.close(fd)
    os.chmod(DB_PATH, 0o600)
    conn = sqlite3.connect(DB_PATH, timeout=5.0)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA journal_mode=WAL;")
    conn.execute("PRAGMA busy_timeout=5000;")
    conn.execute("PRAGMA foreign_keys=ON;")
    return conn

def init_db():
    conn = get_connection()
    cursor = conn.cursor()
    
    # 1. Users table
    cursor.execute("""
    CREATE TABLE IF NOT EXISTS users (
        id TEXT PRIMARY KEY,
        name TEXT NOT NULL,
        email TEXT,
        gender TEXT DEFAULT 'male',
        experience_level TEXT DEFAULT 'intermediate',
        goal_archetype TEXT DEFAULT 'Athletic Lean',
        goal_avatar_url TEXT,
        selfie_path TEXT,
        face_embedding BLOB,
        equipment_preset TEXT DEFAULT 'Home Gym',
        created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
        updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
    )
    """)
    
    # 2. Weekly Check-ins & Photo Gallery
    cursor.execute("""
    CREATE TABLE IF NOT EXISTS weekly_checkins (
        id TEXT PRIMARY KEY,
        user_id TEXT NOT NULL,
        week_number INTEGER NOT NULL,
        checkin_date DATE NOT NULL,
        front_photo_url TEXT,
        side_photo_url TEXT,
        back_photo_url TEXT,
        weight_lbs REAL,
        body_fat_est REAL,
        ai_analysis TEXT,
        created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
        FOREIGN KEY(user_id) REFERENCES users(id)
    )
    """)
    
    # 3. Personalized Exercise Videos
    cursor.execute("""
    CREATE TABLE IF NOT EXISTS personalized_videos (
        id TEXT PRIMARY KEY,
        user_id TEXT NOT NULL,
        exercise_id TEXT NOT NULL,
        front_video_path TEXT,
        side_video_path TEXT,
        dual_video_path TEXT,
        thumb_path TEXT,
        status TEXT DEFAULT 'ready',
        created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
        FOREIGN KEY(user_id) REFERENCES users(id),
        UNIQUE(user_id, exercise_id)
    )
    """)
    
    # 4. Workouts & Logs
    cursor.execute("""
    CREATE TABLE IF NOT EXISTS workout_history (
        id TEXT PRIMARY KEY,
        user_id TEXT NOT NULL,
        title TEXT NOT NULL,
        plan_json TEXT NOT NULL,
        completed_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
        FOREIGN KEY(user_id) REFERENCES users(id)
    )
    """)
    
    # 5. Offline sync records and this database's identity. Only adds tables; existing rows are untouched.
    from .sync_store import create_tables
    create_tables(conn)

    conn.commit()
    conn.close()

if __name__ == "__main__":
    init_db()
    print("Database initialized successfully at:", DB_PATH)
