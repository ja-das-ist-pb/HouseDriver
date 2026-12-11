import sqlite3
from pathlib import Path
from typing import Optional
from uuid import uuid4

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

            CREATE TABLE IF NOT EXISTS file_shares (
                nodeId       TEXT NOT NULL REFERENCES file_nodes(id)
                             ON DELETE CASCADE,
                userId       TEXT NOT NULL REFERENCES users(id)
                             ON DELETE CASCADE,
                permission   TEXT NOT NULL
                             CHECK (permission IN ('read', 'edit', 'none')),
                PRIMARY KEY (nodeId, userId)
            );

            CREATE TABLE IF NOT EXISTS access_tokens (
                tokenHash    TEXT PRIMARY KEY,
                userId       TEXT NOT NULL REFERENCES users(id)
                             ON DELETE CASCADE,
                expiresAt    INTEGER NOT NULL
            );

            CREATE UNIQUE INDEX IF NOT EXISTS users_username_nocase
                ON users(username COLLATE NOCASE);

            CREATE UNIQUE INDEX IF NOT EXISTS file_nodes_sibling_name_nocase
                ON file_nodes(ownerId, parentId, name COLLATE NOCASE);
            """
        )
        columns = {
            row["name"]
            for row in connection.execute("PRAGMA table_info(file_nodes)")
        }
        if "originalParentId" not in columns:
            connection.execute(
                "ALTER TABLE file_nodes ADD COLUMN originalParentId TEXT"
            )
        connection.commit()
    finally:
        connection.close()


def register_account(user: User) -> bool:
    connection = connect()
    try:
        existing = connection.execute(
            "SELECT 1 FROM users WHERE lower(username) = lower(?)",
            (user.username,),
        ).fetchone()
        if existing is not None:
            return False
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


def ensure_user_storage(user: User) -> None:
    if __package__:
        from .storage import user_storage_root
    else:
        from storage import user_storage_root

    user_root = user_storage_root(user.username)
    user_root.mkdir(parents=True, exist_ok=True)
    for folder_name in ("mycloud", "sharewithme", "garbage"):
        (user_root / folder_name).mkdir(exist_ok=True)

    connection = connect()
    try:
        for folder_name in ("mycloud", "garbage"):
            existing = connection.execute(
                """
                SELECT id FROM file_nodes
                WHERE ownerId = ? AND parentId IS NULL AND name = ?
                """,
                (user.id, folder_name),
            ).fetchone()
            if existing is None:
                connection.execute(
                    """
                    INSERT INTO file_nodes
                        (id, ownerId, parentId, name, isDirectory, size, storagePath)
                    VALUES (?, ?, NULL, ?, 1, 0, ?)
                    """,
                    (
                        str(uuid4()),
                        user.id,
                        folder_name,
                        (Path(user.username) / folder_name).as_posix(),
                    ),
                )
        connection.commit()
    finally:
        connection.close()


def initialize_all_user_storage() -> None:
    connection = connect()
    try:
        rows = connection.execute(
            "SELECT id, username, passwordHash, role FROM users"
        ).fetchall()
    finally:
        connection.close()

    for row in rows:
        ensure_user_storage(
            User(
                id=row["id"],
                username=row["username"],
                passwordHash=row["passwordHash"],
                role=row["role"],
            )
        )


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


def get_user_by_id(user_id: str) -> Optional[User]:
    connection = connect()
    try:
        row = connection.execute(
            """
            SELECT id, username, passwordHash, role
            FROM users
            WHERE id = ?
            """,
            (user_id,),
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


def get_username(user_id: str) -> Optional[str]:
    connection = connect()
    try:
        row = connection.execute(
            "SELECT username FROM users WHERE id = ?", (user_id,)
        ).fetchone()
        return None if row is None else row["username"]
    finally:
        connection.close()


def create_access_token(
    token_hash: str, user_id: str, expires_at: int, now: int
) -> None:
    connection = connect()
    try:
        connection.execute("DELETE FROM access_tokens WHERE expiresAt <= ?", (now,))
        connection.execute(
            """
            INSERT INTO access_tokens (tokenHash, userId, expiresAt)
            VALUES (?, ?, ?)
            """,
            (token_hash, user_id, expires_at),
        )
        connection.commit()
    finally:
        connection.close()


def get_user_for_token(token_hash: str, now: int) -> Optional[User]:
    connection = connect()
    try:
        row = connection.execute(
            """
            SELECT users.id, users.username, users.passwordHash, users.role
            FROM access_tokens
            JOIN users ON users.id = access_tokens.userId
            WHERE access_tokens.tokenHash = ? AND access_tokens.expiresAt > ?
            """,
            (token_hash, now),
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


def revoke_access_token(token_hash: str) -> None:
    connection = connect()
    try:
        connection.execute(
            "DELETE FROM access_tokens WHERE tokenHash = ?", (token_hash,)
        )
        connection.commit()
    finally:
        connection.close()


def get_root_node(owner_id: str, name: str) -> Optional[sqlite3.Row]:
    connection = connect()
    try:
        return connection.execute(
            """
            SELECT * FROM file_nodes
            WHERE ownerId = ? AND parentId IS NULL AND name = ?
            """,
            (owner_id, name),
        ).fetchone()
    finally:
        connection.close()


def get_node(node_id: str) -> Optional[sqlite3.Row]:
    connection = connect()
    try:
        return connection.execute(
            "SELECT * FROM file_nodes WHERE id = ?", (node_id,)
        ).fetchone()
    finally:
        connection.close()


def get_child(owner_id: str, parent_id: str, name: str) -> Optional[sqlite3.Row]:
    connection = connect()
    try:
        return connection.execute(
            """
            SELECT * FROM file_nodes
            WHERE ownerId = ? AND parentId = ? AND name = ?
            """,
            (owner_id, parent_id, name),
        ).fetchone()
    finally:
        connection.close()


def list_children(owner_id: str, parent_id: str) -> list[sqlite3.Row]:
    connection = connect()
    try:
        return connection.execute(
            """
            SELECT * FROM file_nodes
            WHERE ownerId = ? AND parentId = ?
            ORDER BY isDirectory DESC, name COLLATE NOCASE
            """,
            (owner_id, parent_id),
        ).fetchall()
    finally:
        connection.close()


def list_direct_shares(user_id: str) -> list[sqlite3.Row]:
    connection = connect()
    try:
        rows = connection.execute(
            """
            SELECT file_nodes.*
            FROM file_shares
            JOIN file_nodes ON file_nodes.id = file_shares.nodeId
            WHERE file_shares.userId = ?
            ORDER BY file_nodes.name COLLATE NOCASE
            """,
            (user_id,),
        ).fetchall()

        top_level = []
        for row in rows:
            if _effective_permission(connection, row["id"], user_id) is None:
                continue
            parent_id = row["parentId"]
            has_shared_ancestor = False
            while parent_id is not None:
                if _effective_permission(connection, parent_id, user_id) is not None:
                    has_shared_ancestor = True
                    break
                parent = connection.execute(
                    "SELECT parentId FROM file_nodes WHERE id = ?", (parent_id,)
                ).fetchone()
                parent_id = None if parent is None else parent["parentId"]
            if not has_shared_ancestor:
                top_level.append(row)
        return top_level
    finally:
        connection.close()


def get_effective_permission(node_id: str, user_id: str) -> Optional[str]:
    connection = connect()
    try:
        return _effective_permission(connection, node_id, user_id)
    finally:
        connection.close()


def _effective_permission(
    connection: sqlite3.Connection, node_id: str, user_id: str
) -> Optional[str]:
    node = connection.execute(
        "SELECT ownerId FROM file_nodes WHERE id = ?", (node_id,)
    ).fetchone()
    if node is None:
        return None
    if node["ownerId"] == user_id:
        return "owner"
    row = connection.execute(
        """
        WITH RECURSIVE ancestors(id, parentId, depth) AS (
            SELECT id, parentId, 0 FROM file_nodes WHERE id = ?
            UNION ALL
            SELECT parent.id, parent.parentId, ancestors.depth + 1
            FROM file_nodes AS parent
            JOIN ancestors ON parent.id = ancestors.parentId
        )
        SELECT file_shares.permission
        FROM ancestors
        JOIN file_shares ON file_shares.nodeId = ancestors.id
        WHERE file_shares.userId = ?
        ORDER BY ancestors.depth
        LIMIT 1
        """,
        (node_id, user_id),
    ).fetchone()
    if row is None or row["permission"] == "none":
        return None
    return row["permission"]


def create_file_node(node: dict) -> None:
    connection = connect()
    try:
        connection.execute(
            """
            INSERT INTO file_nodes
                (id, ownerId, parentId, name, isDirectory, size, mimeType, storagePath)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (
                node["id"],
                node["ownerId"],
                node["parentId"],
                node["name"],
                int(node["isDirectory"]),
                node["size"],
                node["mimeType"],
                node["storagePath"],
            ),
        )
        connection.commit()
    except sqlite3.IntegrityError:
        connection.rollback()
        raise
    finally:
        connection.close()


def create_file_nodes(nodes: list[dict]) -> None:
    connection = connect()
    try:
        connection.executemany(
            """
            INSERT INTO file_nodes
                (id, ownerId, parentId, name, isDirectory, size, mimeType, storagePath)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """,
            [
                (
                    node["id"],
                    node["ownerId"],
                    node["parentId"],
                    node["name"],
                    int(node["isDirectory"]),
                    node["size"],
                    node["mimeType"],
                    node["storagePath"],
                )
                for node in nodes
            ],
        )
        connection.commit()
    except sqlite3.IntegrityError:
        connection.rollback()
        raise
    finally:
        connection.close()


def update_file_node(
    node_id: str, size: int, mime_type: Optional[str]
) -> None:
    connection = connect()
    try:
        connection.execute(
            "UPDATE file_nodes SET size = ?, mimeType = ? WHERE id = ?",
            (size, mime_type, node_id),
        )
        connection.commit()
    finally:
        connection.close()


def rename_file_node(
    node_id: str,
    new_name: str,
    storage_paths: dict[str, str],
) -> None:
    connection = connect()
    try:
        connection.execute("BEGIN IMMEDIATE")
        node = connection.execute(
            "SELECT ownerId, parentId FROM file_nodes WHERE id = ?", (node_id,)
        ).fetchone()
        if node is None:
            raise sqlite3.IntegrityError("File or folder no longer exists")
        duplicate = connection.execute(
            """
            SELECT 1 FROM file_nodes
            WHERE ownerId = ? AND parentId IS ? AND name = ? COLLATE NOCASE
                AND id != ?
            """,
            (node["ownerId"], node["parentId"], new_name, node_id),
        ).fetchone()
        if duplicate is not None:
            raise sqlite3.IntegrityError("A file or folder already exists")
        connection.execute(
            "UPDATE file_nodes SET name = ? WHERE id = ?", (new_name, node_id)
        )
        connection.executemany(
            "UPDATE file_nodes SET storagePath = ? WHERE id = ?",
            [(path, child_id) for child_id, path in storage_paths.items()],
        )
        connection.commit()
    except sqlite3.Error:
        connection.rollback()
        raise
    finally:
        connection.close()


def move_file_node(
    node_id: str,
    destination_id: str,
    storage_paths: dict[str, str],
) -> None:
    connection = connect()
    try:
        connection.execute("BEGIN IMMEDIATE")
        node = connection.execute(
            "SELECT ownerId, name FROM file_nodes WHERE id = ?", (node_id,)
        ).fetchone()
        destination = connection.execute(
            "SELECT ownerId FROM file_nodes WHERE id = ?", (destination_id,)
        ).fetchone()
        if node is None or destination is None:
            raise sqlite3.IntegrityError("File or folder no longer exists")
        if node["ownerId"] != destination["ownerId"]:
            raise sqlite3.IntegrityError(
                "Cannot move an item to another owner's folder"
            )
        duplicate = connection.execute(
            """
            SELECT 1 FROM file_nodes
            WHERE ownerId = ? AND parentId = ? AND name = ? COLLATE NOCASE
                AND id != ?
            """,
            (node["ownerId"], destination_id, node["name"], node_id),
        ).fetchone()
        if duplicate is not None:
            raise sqlite3.IntegrityError("A file or folder already exists")
        connection.execute(
            "UPDATE file_nodes SET parentId = ? WHERE id = ?",
            (destination_id, node_id),
        )
        connection.executemany(
            "UPDATE file_nodes SET storagePath = ? WHERE id = ?",
            [(path, child_id) for child_id, path in storage_paths.items()],
        )
        connection.commit()
    except sqlite3.Error:
        connection.rollback()
        raise
    finally:
        connection.close()


def set_share(
    node_id: str, user_id: str, permission: Optional[str]
) -> None:
    connection = connect()
    try:
        if permission is None:
            connection.execute(
                "DELETE FROM file_shares WHERE nodeId = ? AND userId = ?",
                (node_id, user_id),
            )
        else:
            connection.execute(
                """
                INSERT INTO file_shares (nodeId, userId, permission)
                VALUES (?, ?, ?)
                ON CONFLICT(nodeId, userId)
                DO UPDATE SET permission = excluded.permission
                """,
                (node_id, user_id, permission),
            )
        connection.commit()
    finally:
        connection.close()


def get_subtree(node_id: str) -> list[sqlite3.Row]:
    connection = connect()
    try:
        return connection.execute(
            """
            WITH RECURSIVE subtree(id, parentId, depth) AS (
                SELECT id, parentId, 0 FROM file_nodes WHERE id = ?
                UNION ALL
                SELECT child.id, child.parentId, subtree.depth + 1
                FROM file_nodes AS child
                JOIN subtree ON child.parentId = subtree.id
            )
            SELECT file_nodes.*
            FROM subtree
            JOIN file_nodes ON file_nodes.id = subtree.id
            ORDER BY subtree.depth
            """,
            (node_id,),
        ).fetchall()
    finally:
        connection.close()


def move_subtree_to_garbage(
    node_id: str,
    garbage_parent_id: str,
    storage_paths: dict[str, str],
) -> None:
    connection = connect()
    try:
        node_ids = list(storage_paths)
        connection.execute(
            "DELETE FROM file_shares WHERE nodeId IN ({})".format(
                ",".join("?" for _ in node_ids)
            ),
            node_ids,
        )
        connection.execute(
            """
            UPDATE file_nodes
            SET originalParentId = parentId, parentId = ?
            WHERE id = ?
            """,
            (garbage_parent_id, node_id),
        )
        connection.executemany(
            "UPDATE file_nodes SET storagePath = ? WHERE id = ?",
            [(path, node_id) for node_id, path in storage_paths.items()],
        )
        connection.commit()
    except sqlite3.Error:
        connection.rollback()
        raise
    finally:
        connection.close()


def restore_file_node(
    node_id: str,
    destination_id: str,
    storage_paths: dict[str, str],
) -> None:
    connection = connect()
    try:
        connection.execute("BEGIN IMMEDIATE")
        node = connection.execute(
            "SELECT ownerId, name FROM file_nodes WHERE id = ?", (node_id,)
        ).fetchone()
        destination = connection.execute(
            "SELECT ownerId FROM file_nodes WHERE id = ?", (destination_id,)
        ).fetchone()
        if node is None or destination is None:
            raise sqlite3.IntegrityError("File or folder no longer exists")
        if node["ownerId"] != destination["ownerId"]:
            raise sqlite3.IntegrityError(
                "Cannot restore an item to another owner's folder"
            )
        duplicate = connection.execute(
            """
            SELECT 1 FROM file_nodes
            WHERE ownerId = ? AND parentId = ? AND name = ? COLLATE NOCASE
                AND id != ?
            """,
            (node["ownerId"], destination_id, node["name"], node_id),
        ).fetchone()
        if duplicate is not None:
            raise sqlite3.IntegrityError("A file or folder already exists")
        connection.execute(
            """
            UPDATE file_nodes
            SET parentId = ?, originalParentId = NULL
            WHERE id = ?
            """,
            (destination_id, node_id),
        )
        connection.executemany(
            "UPDATE file_nodes SET storagePath = ? WHERE id = ?",
            [(path, child_id) for child_id, path in storage_paths.items()],
        )
        connection.commit()
    except sqlite3.Error:
        connection.rollback()
        raise
    finally:
        connection.close()


def permanently_delete_subtree(node_id: str) -> None:
    connection = connect()
    try:
        connection.execute("BEGIN IMMEDIATE")
        rows = connection.execute(
            """
            WITH RECURSIVE subtree(id, depth) AS (
                SELECT id, 0 FROM file_nodes WHERE id = ?
                UNION ALL
                SELECT child.id, subtree.depth + 1
                FROM file_nodes AS child
                JOIN subtree ON child.parentId = subtree.id
            )
            SELECT id FROM subtree ORDER BY depth DESC
            """,
            (node_id,),
        ).fetchall()
        if not rows:
            raise sqlite3.IntegrityError("File or folder no longer exists")
        connection.executemany(
            "DELETE FROM file_nodes WHERE id = ?",
            [(row["id"],) for row in rows],
        )
        connection.commit()
    except sqlite3.Error:
        connection.rollback()
        raise
    finally:
        connection.close()
