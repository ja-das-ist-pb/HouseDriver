import sqlite3
from pathlib import Path
from typing import Optional

if __package__:
    from .model import User
else:
    from model import User


DB_PATH = Path(__file__).resolve().parent / "database" / "app.db"
STORAGE_ROOT = Path(__file__).resolve().parent / "root"


def connect() -> sqlite3.Connection:
    DB_PATH.parent.mkdir(parents=True, exist_ok=True)
    connection = sqlite3.connect(DB_PATH, timeout=10)
    connection.row_factory = sqlite3.Row
    connection.execute("PRAGMA foreign_keys = ON")
    return connection


def db_init() -> None:
    connection = connect()
    try:
        connection.executescript(
            """
            CREATE TABLE IF NOT EXISTS users (
                id           TEXT PRIMARY KEY,
                username     TEXT NOT NULL UNIQUE,
                passwordHash TEXT NOT NULL,
                role         TEXT NOT NULL DEFAULT 'user'
            );

            CREATE TABLE IF NOT EXISTS file_nodes (
                id           TEXT PRIMARY KEY,
                ownerId      TEXT NOT NULL REFERENCES users(id),
                parentId     TEXT REFERENCES file_nodes(id),
                name         TEXT NOT NULL,
                isDirectory  INTEGER NOT NULL DEFAULT 0
                             CHECK (isDirectory IN (0, 1)),
                size         INTEGER NOT NULL DEFAULT 0,
                mimeType     TEXT,
                storagePath  TEXT,
                UNIQUE (ownerId, parentId, name)
            );
            """
        )
        connection.commit()
    finally:
        connection.close()


def register_account(user: User) -> bool:
    connection = connect()
    try:
        connection.execute(
            """
            INSERT INTO users (id, username, passwordHash, role)
            VALUES (?, ?, ?, ?)
            """,
            (user.id, user.username, user.passwordHash, user.role),
        )
        connection.commit()
        return True
    except sqlite3.IntegrityError:
        connection.rollback()
        return False
    finally:
        connection.close()


def get_user(username: str) -> Optional[User]:
    connection = connect()
    try:
        row = connection.execute(
            """
            SELECT id, username, passwordHash, role
            FROM users
            WHERE username = ?
            """,
            (username,),
        ).fetchone()
        if row is None:
            return None
        return User(
            id=row["id"],
            username=row["username"],
            passwordHash=row["passwordHash"],
            role=row["role"],
        )
    finally:
        connection.close()
