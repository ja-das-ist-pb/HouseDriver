#!/usr/bin/env python3
"""Local-only mock backend for HomeDrive Login / Signup API testing.

This is a development test server, not a production backend.
It stores test users in a local SQLite database beside this file.
"""

from __future__ import annotations

import hashlib
import hmac
import json
import os
import secrets
import sqlite3
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any

HOST = "127.0.0.1"
PORT = int(os.environ.get("HOMEDRIVE_PORT", "8080"))
DB_PATH = Path(__file__).with_name("test_users.db")
PBKDF2_ITERATIONS = 200_000


def get_connection() -> sqlite3.Connection:
    connection = sqlite3.connect(DB_PATH, timeout=10)
    connection.row_factory = sqlite3.Row
    return connection


def initialize_database() -> None:
    with get_connection() as connection:
        connection.execute(
            """
            CREATE TABLE IF NOT EXISTS users (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                username TEXT NOT NULL UNIQUE,
                password_salt BLOB NOT NULL,
                password_hash BLOB NOT NULL,
                created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
            )
            """
        )


def hash_password(password: str, salt: bytes) -> bytes:
    return hashlib.pbkdf2_hmac(
        "sha256", password.encode("utf-8"), salt, PBKDF2_ITERATIONS
    )


def api_result(status: bool, information: str, user: dict[str, Any] | None = None) -> dict[str, Any]:
    # Keep the response shape aligned with the contract shared by the team.
    return {"status": status, "information": information, "user": user}


class MockAPIHandler(BaseHTTPRequestHandler):
    server_version = "HomeDriveMockBackend/1.0"

    def log_message(self, format: str, *args: Any) -> None:
        # Keep the terminal output readable while still showing requests.
        print(f"[{self.log_date_time_string()}] {format % args}")

    def send_json(self, status_code: int, payload: dict[str, Any]) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status_code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def read_json(self) -> dict[str, Any] | None:
        try:
            content_length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            return None

        if content_length <= 0 or content_length > 1_048_576:
            return None

        try:
            raw_body = self.rfile.read(content_length)
            value = json.loads(raw_body.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError):
            return None

        return value if isinstance(value, dict) else None

    def do_GET(self) -> None:
        if self.path == "/health":
            self.send_json(200, {"status": True, "information": "Mock backend is running"})
            return

        self.send_json(404, api_result(False, "Endpoint not found"))

    def do_POST(self) -> None:
        if self.path not in ("/user/register", "/user/login"):
            self.send_json(404, api_result(False, "Endpoint not found"))
            return

        data = self.read_json()
        if data is None:
            self.send_json(400, api_result(False, "Request body must be a valid JSON object"))
            return

        # Temporary test contract: {"username": "...", "password": "..."}
        username = data.get("username")
        password = data.get("password")

        if not isinstance(username, str) or not isinstance(password, str):
            self.send_json(400, api_result(False, "username and password must be strings"))
            return

        username = username.strip()
        if not username or not password:
            self.send_json(200, api_result(False, "Username and password are required"))
            return

        if self.path == "/user/register":
            self.handle_signup(username, password)
        else:
            self.handle_login(username, password)

    def handle_signup(self, username: str, password: str) -> None:
        salt = secrets.token_bytes(16)
        password_hash = hash_password(password, salt)

        try:
            with get_connection() as connection:
                cursor = connection.execute(
                    "INSERT INTO users (username, password_salt, password_hash) VALUES (?, ?, ?)",
                    (username, salt, password_hash),
                )
                user_id = cursor.lastrowid
        except sqlite3.IntegrityError:
            self.send_json(200, api_result(False, "Username already exists"))
            return
        except sqlite3.Error:
            self.send_json(500, api_result(False, "Database error during signup"))
            return

        self.send_json(
            200,
            api_result(True, "Registration successful", {"id": user_id, "username": username}),
        )


    def handle_login(self, username: str, password: str) -> None:
        print("[LOGIN DEBUG] handle_login reached", flush=True)

        try:
            with get_connection() as connection:
                user = connection.execute(
                    "SELECT id, username, password_salt, password_hash FROM users WHERE username = ?",
                    (username,),
                ).fetchone()

                print("[LOGIN DEBUG] DB_PATH:", DB_PATH.resolve(), flush=True)
                print("[LOGIN DEBUG] username:", repr(username), flush=True)
                print("[LOGIN DEBUG] account found:", user is not None, flush=True)

        except sqlite3.Error:
            self.send_json(
                500,
                api_result(False, "Database error during login")
            )
            return

        if user is None:
            self.send_json(
                200,
                api_result(False, "Invalid username or password")
            )
            return

        expected_hash = bytes(user["password_hash"])
        actual_hash = hash_password(
            password,
            bytes(user["password_salt"])
        )

        password_matches = hmac.compare_digest(
            actual_hash,
            expected_hash
        )

        print("[LOGIN DEBUG] password matches:", password_matches, flush=True)

        if not password_matches:
            self.send_json(
                200,
                api_result(False, "Invalid username or password")
            )
            return

        self.send_json(
            200,
            api_result(
                True,
                "Login successful",
                {"id": user["id"], "username": user["username"]},
            ),
        )


def main() -> None:
    initialize_database()
    server = ThreadingHTTPServer((HOST, PORT), MockAPIHandler)
    print("HomeDrive mock backend is running.")
    print(f"Health check: http://{HOST}:{PORT}/health")
    print(f"Signup API:   http://{HOST}:{PORT}/user/register")
    print(f"Login API:    http://{HOST}:{PORT}/user/login")
    print(f"SQLite DB:    {DB_PATH}")
    print("Press Ctrl+C to stop the server.")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nStopping mock backend...")
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
