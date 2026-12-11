import asyncio
import io
import json
import sqlite3
import tempfile
import time
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch

from fastapi import HTTPException, Request
from fastapi.security import HTTPAuthorizationCredentials

from src.backend import crud, storage, util
from src.backend.main import (
    ACCESS_TOKEN_LIFETIME,
    app,
    authenticated_user,
    create_folder,
    download_file,
    list_files,
    lifespan,
    login,
    move_file_or_folder,
    move_file_to_garbage,
    permanently_delete_from_garbage,
    register,
    rename_file_or_folder,
    restore_file_from_garbage,
    replace_file_content,
    search_files,
    set_file_permission,
    upload_file,
    upload_folder,
)
from src.backend.model import (
    CreateFolderRequest,
    Credentials,
    FileItemRequest,
    MoveRequest,
    PermissionRequest,
    RenameRequest,
    User,
)


class BackendFileAPITest(unittest.TestCase):
    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        self.db_path_patch = patch.object(
            crud, "DB_PATH", Path(self.temp_dir.name) / "users.db"
        )
        self.storage_root_patch = patch.object(
            crud, "STORAGE_ROOT", Path(self.temp_dir.name) / "root"
        )
        self.db_path_patch.start()
        self.storage_root_patch.start()
        crud.db_init()

    def tearDown(self):
        self.storage_root_patch.stop()
        self.db_path_patch.stop()
        self.temp_dir.cleanup()

    def create_user(self, username):
        result = register(
            Credentials(username=username, password="test-password")
        )
        self.assertTrue(result["status"])
        return crud.get_user(username)

    def request_with_body(self, body):
        messages = [
            {"type": "http.request", "body": body, "more_body": False}
        ]

        async def receive():
            return messages.pop(0)

        return Request(
            {
                "type": "http",
                "method": "POST",
                "path": "/files/upload",
                "headers": [],
                "query_string": b"",
            },
            receive,
        )

    async def run_lifespan(self):
        async with lifespan(app):
            pass

    async def call_app(self, method, path, body=b"", token=None, content_type=None):
        messages = [{"type": "http.request", "body": body, "more_body": False}]
        response_messages = []
        response_complete = asyncio.Event()
        headers = []
        if token is not None:
            headers.append((b"authorization", f"Bearer {token}".encode("ascii")))
        if content_type is not None:
            headers.append((b"content-type", content_type.encode("ascii")))
        path_part, separator, query_part = path.partition("?")

        async def receive():
            if messages:
                return messages.pop(0)
            await response_complete.wait()
            return {"type": "http.disconnect"}

        async def send(message):
            response_messages.append(message)
            if (
                message["type"] == "http.response.body"
                and not message.get("more_body", False)
            ):
                response_complete.set()

        await app(
            {
                "type": "http",
                "asgi": {"version": "3.0", "spec_version": "2.3"},
                "http_version": "1.1",
                "method": method,
                "scheme": "http",
                "path": path_part,
                "raw_path": path_part.encode("ascii"),
                "query_string": query_part.encode("ascii") if separator else b"",
                "root_path": "",
                "headers": headers,
                "client": ("test", 12345),
                "server": ("test", 8000),
            },
            receive,
            send,
        )
        response_body = b"".join(
            message.get("body", b"")
            for message in response_messages
            if message["type"] == "http.response.body"
        )
        response_start = next(
            message
            for message in response_messages
            if message["type"] == "http.response.start"
        )
        response_headers = dict(response_start["headers"])
        if response_body and response_headers.get(b"content-type", b"").startswith(
            b"application/json"
        ):
            payload = json.loads(response_body)
        else:
            payload = response_body or None
        return response_start["status"], payload

    def test_registration_creates_private_user_storage(self):
        result = register(
            Credentials(username="demo", password="test-password")
        )
        duplicate = register(
            Credentials(username="demo", password="test-password")
        )
        case_duplicate = register(
            Credentials(username="DEMO", password="test-password")
        )
        stored_user = crud.get_user("demo")
        user_root = crud.STORAGE_ROOT / "demo"

        self.assertTrue(result["status"])
        self.assertEqual(result["user"]["username"], "demo")
        self.assertNotIn("passwordHash", result["user"])
        self.assertFalse(duplicate["status"])
        self.assertFalse(case_duplicate["status"])
        self.assertIsNotNone(stored_user)
        self.assertNotEqual(stored_user.passwordHash, "test-password")
        for folder in ("mycloud", "sharewithme", "garbage"):
            self.assertTrue((user_root / folder).is_dir())

    def test_database_initialization_adds_restore_metadata_to_existing_schema(self):
        legacy_path = Path(self.temp_dir.name) / "legacy.db"
        with patch.object(crud, "DB_PATH", legacy_path):
            connection = sqlite3.connect(legacy_path)
            try:
                connection.executescript(
                    """
                    CREATE TABLE users (
                        id TEXT PRIMARY KEY,
                        username TEXT NOT NULL UNIQUE,
                        passwordHash TEXT NOT NULL,
                        role TEXT NOT NULL DEFAULT 'user'
                    );
                    CREATE TABLE file_nodes (
                        id TEXT PRIMARY KEY,
                        ownerId TEXT NOT NULL REFERENCES users(id),
                        parentId TEXT REFERENCES file_nodes(id),
                        name TEXT NOT NULL,
                        isDirectory INTEGER NOT NULL DEFAULT 0,
                        size INTEGER NOT NULL DEFAULT 0,
                        mimeType TEXT,
                        storagePath TEXT,
                        UNIQUE (ownerId, parentId, name)
                    );
                    """
                )
            finally:
                connection.close()

            crud.db_init()
            connection = crud.connect()
            try:
                columns = {
                    row["name"]
                    for row in connection.execute("PRAGMA table_info(file_nodes)")
                }
            finally:
                connection.close()

        self.assertIn("originalParentId", columns)

    def test_startup_initializes_storage_for_existing_accounts(self):
        user = User(
            id="legacy-user-id",
            username="legacy",
            passwordHash=util.hash_password("test-password"),
        )
        self.assertTrue(crud.register_account(user))

        asyncio.run(self.run_lifespan())

        self.assertTrue((crud.STORAGE_ROOT / "legacy" / "mycloud").is_dir())
        self.assertEqual(list_files("mycloud", user)["items"], [])

    def test_login_issues_and_revokes_expiring_bearer_token(self):
        self.create_user("demo")
        response = login(
            Credentials(username="demo", password="test-password")
        )
        credentials = HTTPAuthorizationCredentials(
            scheme="Bearer", credentials=response["access_token"]
        )

        self.assertTrue(response["status"])
        self.assertEqual(response["expires_in"], ACCESS_TOKEN_LIFETIME)
        self.assertEqual(authenticated_user(credentials).username, "demo")
        crud.revoke_access_token(util.hash_access_token(response["access_token"]))
        with self.assertRaises(HTTPException) as error:
            authenticated_user(credentials)
        self.assertEqual(error.exception.status_code, 401)

    def test_expired_bearer_token_is_rejected(self):
        user = self.create_user("demo")
        now = int(time.time())
        token = "expired-test-token"
        token_hash = util.hash_access_token(token)
        crud.create_access_token(token_hash, user.id, now - 1, now - 2)

        with self.assertRaises(HTTPException) as error:
            authenticated_user(
                HTTPAuthorizationCredentials(
                    scheme="Bearer", credentials=token
                )
            )
        self.assertEqual(error.exception.status_code, 401)

    def test_private_files_and_inherited_read_and_edit_permissions(self):
        owner = self.create_user("owner")
        recipient = self.create_user("recipient")
        create_folder(
            CreateFolderRequest(parent="mycloud", name="Documents"), owner
        )
        upload = asyncio.run(
            upload_file(
                self.request_with_body(b"private"),
                folder="mycloud/Documents",
                filename="notes.txt",
                user=owner,
            )
        )
        self.assertEqual(upload["item"]["owner"], owner.username)
        self.assertEqual(list_files("mycloud", recipient)["items"], [])
        with self.assertRaises(HTTPException) as error:
            list_files("mycloud/Documents", recipient)
        self.assertEqual(error.exception.status_code, 404)

        set_file_permission(
            PermissionRequest(
                path="mycloud/Documents",
                username=recipient.username,
                permission="read",
            ),
            owner,
        )
        shared = list_files("sharewithme", recipient)["items"]
        self.assertEqual([item["name"] for item in shared], ["Documents"])
        shared_files = list_files("sharewithme/Documents", recipient)["items"]
        self.assertEqual([item["name"] for item in shared_files], ["notes.txt"])
        downloaded = download_file(shared_files[0]["id"], recipient)
        self.assertEqual(Path(downloaded.path).read_bytes(), b"private")
        with self.assertRaises(HTTPException) as error:
            asyncio.run(
                replace_file_content(
                    self.request_with_body(b"not allowed"),
                    shared_files[0]["id"],
                    recipient,
                )
            )
        self.assertEqual(error.exception.status_code, 403)
        set_file_permission(
            PermissionRequest(
                path="mycloud/Documents/notes.txt",
                username=recipient.username,
                permission="edit",
            ),
            owner,
        )
        asyncio.run(
            replace_file_content(
                self.request_with_body(b"edited by recipient"),
                shared_files[0]["id"],
                recipient,
            )
        )
        stored_file = crud.get_node(shared_files[0]["id"])
        self.assertEqual(
            (crud.STORAGE_ROOT / stored_file["storagePath"]).read_bytes(),
            b"edited by recipient",
        )
        set_file_permission(
            PermissionRequest(
                path="mycloud/Documents/notes.txt",
                username=recipient.username,
                permission="none",
            ),
            owner,
        )
        self.assertEqual(
            list_files("sharewithme/Documents", recipient)["items"], []
        )
        set_file_permission(
            PermissionRequest(
                path="mycloud/Documents/notes.txt",
                username=recipient.username,
                permission="inherit",
            ),
            owner,
        )
        self.assertEqual(
            [item["name"] for item in list_files(
                "sharewithme/Documents", recipient
            )["items"]],
            ["notes.txt"],
        )
        with self.assertRaises(HTTPException) as error:
            create_folder(
                CreateFolderRequest(
                    parent="sharewithme/Documents", name="Denied"
                ),
                recipient,
            )
        self.assertEqual(error.exception.status_code, 403)

        set_file_permission(
            PermissionRequest(
                path="mycloud/Documents",
                username=recipient.username,
                permission="edit",
            ),
            owner,
        )
        created = create_folder(
            CreateFolderRequest(
                parent="sharewithme/Documents", name="Recipient folder"
            ),
            recipient,
        )
        self.assertEqual(created["item"]["owner"], owner.username)
        shared_upload = asyncio.run(
            upload_file(
                self.request_with_body(b"shared edit"),
                folder="sharewithme/Documents",
                filename="shared.txt",
                user=recipient,
            )
        )
        self.assertEqual(shared_upload["item"]["owner"], owner.username)

        set_file_permission(
            PermissionRequest(
                path="mycloud/Documents",
                username=recipient.username,
                permission="none",
            ),
            owner,
        )
        self.assertEqual(list_files("sharewithme", recipient)["items"], [])
        with self.assertRaises(HTTPException) as error:
            list_files("sharewithme/Documents", recipient)
        self.assertEqual(error.exception.status_code, 404)

    def test_shared_duplicate_folder_names_can_be_opened_by_id(self):
        first_owner = self.create_user("first")
        second_owner = self.create_user("second")
        recipient = self.create_user("recipient")
        first_folder = create_folder(
            CreateFolderRequest(parent="mycloud", name="Documents"),
            first_owner,
        )
        second_folder = create_folder(
            CreateFolderRequest(parent="mycloud", name="Documents"),
            second_owner,
        )
        for owner in (first_owner, second_owner):
            set_file_permission(
                PermissionRequest(
                    path="mycloud/Documents",
                    username=recipient.username,
                    permission="read",
                ),
                owner,
            )

        shared = list_files("sharewithme", recipient)["items"]

        self.assertEqual([item["name"] for item in shared], ["Documents", "Documents"])
        self.assertEqual(
            {
                tuple(item["name"] for item in list_files(
                    folder_id=folder["item"]["id"], user=recipient
                )["items"])
                for folder in (first_folder, second_folder)
            },
            {()},
        )
        own_folder = crud.get_root_node(recipient.id, "mycloud")
        self.assertEqual(own_folder["name"], "mycloud")
        with self.assertRaises(HTTPException) as error:
            list_files(folder_id=own_folder["id"], user=first_owner)
        self.assertEqual(error.exception.status_code, 404)

    def test_folder_upload_extracts_nested_files_safely(self):
        owner = self.create_user("owner")
        archive_bytes = io.BytesIO()
        with zipfile.ZipFile(archive_bytes, "w") as archive:
            archive.writestr("nested/one.txt", "one")
            archive.writestr("two.txt", "two")

        result = asyncio.run(
            upload_folder(
                self.request_with_body(archive_bytes.getvalue()),
                destination="mycloud",
                name="Uploaded",
                user=owner,
            )
        )
        self.assertEqual(result["item"]["name"], "Uploaded")
        contents = list_files("mycloud/Uploaded", owner)["items"]
        self.assertEqual(
            [item["name"] for item in contents], ["nested", "two.txt"]
        )
        nested_contents = list_files("mycloud/Uploaded/nested", owner)["items"]
        self.assertEqual([item["name"] for item in nested_contents], ["one.txt"])

    def test_zip_slip_paths_are_rejected(self):
        owner = self.create_user("owner")
        archive_bytes = io.BytesIO()
        with zipfile.ZipFile(archive_bytes, "w") as archive:
            archive.writestr("../outside.txt", "outside")

        with self.assertRaises(HTTPException) as error:
            asyncio.run(
                upload_folder(
                    self.request_with_body(archive_bytes.getvalue()),
                    destination="mycloud",
                    name="Unsafe",
                    user=owner,
                )
            )
        self.assertEqual(error.exception.status_code, 400)
        self.assertFalse((crud.STORAGE_ROOT / "outside.txt").exists())

    def test_deleted_items_move_to_garbage(self):
        owner = self.create_user("owner")
        asyncio.run(
            upload_file(
                self.request_with_body(b"to garbage"),
                folder="mycloud",
                filename="old.txt",
                user=owner,
            )
        )

        result = move_file_to_garbage("mycloud/old.txt", owner)

        self.assertTrue(result["status"])
        self.assertEqual(list_files("mycloud", owner)["items"], [])
        garbage_items = list_files("garbage", owner)["items"]
        self.assertEqual([item["name"] for item in garbage_items], ["old.txt"])
        self.assertEqual(
            (crud.STORAGE_ROOT / "owner" / "garbage" / "old.txt").read_bytes(),
            b"to garbage",
        )

    def test_restore_item_returns_it_to_its_original_folder(self):
        owner = self.create_user("owner")
        create_folder(
            CreateFolderRequest(parent="mycloud", name="Documents"), owner
        )
        upload = asyncio.run(
            upload_file(
                self.request_with_body(b"restore me"),
                folder="mycloud/Documents",
                filename="old.txt",
                user=owner,
            )
        )
        move_file_to_garbage("mycloud/Documents/old.txt", owner)

        result = restore_file_from_garbage(
            FileItemRequest(item_id=upload["item"]["id"]), owner
        )

        self.assertTrue(result["status"])
        self.assertEqual(result["path"], "mycloud/Documents/old.txt")
        self.assertEqual(
            [item["name"] for item in list_files("mycloud/Documents", owner)["items"]],
            ["old.txt"],
        )
        self.assertEqual(list_files("garbage", owner)["items"], [])
        self.assertEqual(
            (crud.STORAGE_ROOT / "owner" / "mycloud" / "Documents" / "old.txt").read_bytes(),
            b"restore me",
        )

    def test_restore_folder_keeps_nested_storage_paths(self):
        owner = self.create_user("owner")
        create_folder(
            CreateFolderRequest(parent="mycloud", name="Archive"), owner
        )
        create_folder(
            CreateFolderRequest(parent="mycloud/Archive", name="Nested"), owner
        )
        asyncio.run(
            upload_file(
                self.request_with_body(b"nested file"),
                folder="mycloud/Archive/Nested",
                filename="old.txt",
                user=owner,
            )
        )
        archive = crud.get_child(
            owner.id, crud.get_root_node(owner.id, "mycloud")["id"], "Archive"
        )
        move_file_to_garbage("mycloud/Archive", owner)

        result = restore_file_from_garbage(
            FileItemRequest(item_id=archive["id"]), owner
        )

        self.assertEqual(result["path"], "mycloud/Archive")
        self.assertEqual(
            [item["name"] for item in list_files("mycloud/Archive/Nested", owner)["items"]],
            ["old.txt"],
        )
        self.assertEqual(
            (
                crud.STORAGE_ROOT
                / "owner"
                / "mycloud"
                / "Archive"
                / "Nested"
                / "old.txt"
            ).read_bytes(),
            b"nested file",
        )

    def test_restore_conflict_keeps_item_in_garbage(self):
        owner = self.create_user("owner")
        first = asyncio.run(
            upload_file(
                self.request_with_body(b"original"),
                folder="mycloud",
                filename="same.txt",
                user=owner,
            )
        )
        move_file_to_garbage("mycloud/same.txt", owner)
        asyncio.run(
            upload_file(
                self.request_with_body(b"replacement"),
                folder="mycloud",
                filename="same.txt",
                user=owner,
            )
        )

        with self.assertRaises(HTTPException) as error:
            restore_file_from_garbage(
                FileItemRequest(item_id=first["item"]["id"]), owner
            )

        self.assertEqual(error.exception.status_code, 409)
        self.assertEqual([item["name"] for item in list_files("garbage", owner)["items"]], ["same.txt"])

    def test_permanent_delete_removes_garbage_folder_and_contents(self):
        owner = self.create_user("owner")
        create_folder(CreateFolderRequest(parent="mycloud", name="Archive"), owner)
        upload = asyncio.run(
            upload_file(
                self.request_with_body(b"remove permanently"),
                folder="mycloud/Archive",
                filename="old.txt",
                user=owner,
            )
        )
        archive = crud.get_child(
            owner.id, crud.get_root_node(owner.id, "mycloud")["id"], "Archive"
        )
        move_file_to_garbage("mycloud/Archive", owner)

        result = permanently_delete_from_garbage(archive["id"], owner)

        self.assertTrue(result["status"])
        self.assertIsNone(crud.get_node(archive["id"]))
        self.assertIsNone(crud.get_node(upload["item"]["id"]))
        self.assertFalse((crud.STORAGE_ROOT / "owner" / "garbage" / "Archive").exists())
        self.assertEqual(list_files("garbage", owner)["items"], [])

    def test_rename_file_updates_name_and_keeps_file_contents(self):
        owner = self.create_user("owner")
        upload = asyncio.run(
            upload_file(
                self.request_with_body(b"keep this"),
                folder="mycloud",
                filename="before.txt",
                user=owner,
            )
        )

        result = rename_file_or_folder(
            RenameRequest(item_id=upload["item"]["id"], new_name="after.txt"),
            owner,
        )

        self.assertEqual(result["item"]["name"], "after.txt")
        self.assertEqual(result["item"]["id"], upload["item"]["id"])
        self.assertEqual(list_files("mycloud", owner)["items"][0]["name"], "after.txt")
        node = crud.get_node(upload["item"]["id"])
        self.assertEqual(
            (crud.STORAGE_ROOT / node["storagePath"]).read_bytes(), b"keep this"
        )

    def test_rename_folder_updates_nested_storage_paths(self):
        owner = self.create_user("owner")
        create_folder(
            CreateFolderRequest(parent="mycloud", name="Before"), owner
        )
        uploaded = asyncio.run(
            upload_file(
                self.request_with_body(b"nested"),
                folder="mycloud/Before",
                filename="inside.txt",
                user=owner,
            )
        )
        folder = crud.get_child(
            owner.id,
            crud.get_root_node(owner.id, "mycloud")["id"],
            "Before",
        )

        rename_file_or_folder(
            RenameRequest(item_id=folder["id"], new_name="After"),
            owner,
        )

        self.assertEqual(
            [item["name"] for item in list_files("mycloud/After", owner)["items"]],
            ["inside.txt"],
        )
        nested_node = crud.get_node(uploaded["item"]["id"])
        self.assertTrue(nested_node["storagePath"].endswith("mycloud/After/inside.txt"))
        self.assertEqual(
            (crud.STORAGE_ROOT / nested_node["storagePath"]).read_bytes(), b"nested"
        )
        with self.assertRaises(HTTPException) as error:
            list_files("mycloud/Before", owner)
        self.assertEqual(error.exception.status_code, 404)

    def test_move_folder_updates_nested_storage_paths(self):
        owner = self.create_user("owner")
        create_folder(
            CreateFolderRequest(parent="mycloud", name="Before"), owner
        )
        create_folder(
            CreateFolderRequest(parent="mycloud", name="Destination"), owner
        )
        uploaded = asyncio.run(
            upload_file(
                self.request_with_body(b"nested"),
                folder="mycloud/Before",
                filename="inside.txt",
                user=owner,
            )
        )
        source = crud.get_child(
            owner.id,
            crud.get_root_node(owner.id, "mycloud")["id"],
            "Before",
        )
        destination = crud.get_child(
            owner.id,
            crud.get_root_node(owner.id, "mycloud")["id"],
            "Destination",
        )

        result = move_file_or_folder(
            MoveRequest(item_id=source["id"], destination_id=destination["id"]),
            owner,
        )

        self.assertEqual(result["item"]["id"], source["id"])
        self.assertEqual(
            [item["name"] for item in list_files(
                "mycloud/Destination/Before", owner
            )["items"]],
            ["inside.txt"],
        )
        nested_node = crud.get_node(uploaded["item"]["id"])
        self.assertTrue(
            nested_node["storagePath"].endswith(
                "mycloud/Destination/Before/inside.txt"
            )
        )
        self.assertEqual(
            (crud.STORAGE_ROOT / nested_node["storagePath"]).read_bytes(), b"nested"
        )

    def test_move_rejects_moving_folder_into_itself(self):
        owner = self.create_user("owner")
        create_folder(CreateFolderRequest(parent="mycloud", name="Parent"), owner)
        create_folder(
            CreateFolderRequest(parent="mycloud/Parent", name="Child"), owner
        )
        parent = crud.get_child(
            owner.id,
            crud.get_root_node(owner.id, "mycloud")["id"],
            "Parent",
        )
        child = crud.get_child(owner.id, parent["id"], "Child")

        with self.assertRaises(HTTPException) as error:
            move_file_or_folder(
                MoveRequest(item_id=parent["id"], destination_id=child["id"]),
                owner,
            )

        self.assertEqual(error.exception.status_code, 400)
        self.assertEqual(
            crud.get_node(parent["id"])["storagePath"],
            "owner/mycloud/Parent",
        )

    def test_search_returns_only_visible_recursive_matches(self):
        owner = self.create_user("owner")
        recipient = self.create_user("recipient")
        create_folder(
            CreateFolderRequest(parent="mycloud", name="SharedFolder"), owner
        )
        asyncio.run(
            upload_file(
                self.request_with_body(b"visible"),
                folder="mycloud/SharedFolder",
                filename="target.txt",
                user=owner,
            )
        )
        asyncio.run(
            upload_file(
                self.request_with_body(b"private"),
                folder="mycloud",
                filename="target-private.txt",
                user=owner,
            )
        )
        set_file_permission(
            PermissionRequest(
                path="mycloud/SharedFolder",
                username=recipient.username,
                permission="read",
            ),
            owner,
        )
        shared_folder = crud.get_child(
            owner.id,
            crud.get_root_node(owner.id, "mycloud")["id"],
            "SharedFolder",
        )

        results = search_files("TARGET", recipient)["items"]

        self.assertEqual(len(results), 1)
        self.assertEqual(results[0]["path"], "sharewithme/SharedFolder/target.txt")
        self.assertEqual(results[0]["item"]["name"], "target.txt")
        self.assertEqual(results[0]["parent_id"], shared_folder["id"])

    def test_rename_requires_edit_permission_and_rejects_conflicts(self):
        owner = self.create_user("owner")
        recipient = self.create_user("recipient")
        first = asyncio.run(
            upload_file(
                self.request_with_body(b"first"),
                folder="mycloud",
                filename="first.txt",
                user=owner,
            )
        )
        asyncio.run(
            upload_file(
                self.request_with_body(b"second"),
                folder="mycloud",
                filename="second.txt",
                user=owner,
            )
        )
        set_file_permission(
            PermissionRequest(
                path="mycloud/first.txt",
                username=recipient.username,
                permission="read",
            ),
            owner,
        )

        with self.assertRaises(HTTPException) as error:
            rename_file_or_folder(
                RenameRequest(item_id=first["item"]["id"], new_name="renamed.txt"),
                recipient,
            )
        self.assertEqual(error.exception.status_code, 403)
        with self.assertRaises(HTTPException) as error:
            rename_file_or_folder(
                RenameRequest(item_id=first["item"]["id"], new_name="second.txt"),
                owner,
            )
        self.assertEqual(error.exception.status_code, 409)
        with self.assertRaises(HTTPException) as error:
            rename_file_or_folder(
                RenameRequest(item_id=first["item"]["id"], new_name="../outside.txt"),
                owner,
            )
        self.assertEqual(error.exception.status_code, 400)
        self.assertEqual(
            crud.get_node(first["item"]["id"])["name"], "first.txt"
        )

    def test_edit_permission_allows_rename_but_root_and_garbage_do_not(self):
        owner = self.create_user("owner")
        recipient = self.create_user("recipient")
        upload = asyncio.run(
            upload_file(
                self.request_with_body(b"shared"),
                folder="mycloud",
                filename="shared.txt",
                user=owner,
            )
        )
        set_file_permission(
            PermissionRequest(
                path="mycloud/shared.txt",
                username=recipient.username,
                permission="edit",
            ),
            owner,
        )

        result = rename_file_or_folder(
            RenameRequest(item_id=upload["item"]["id"], new_name="renamed.txt"),
            recipient,
        )

        self.assertEqual(result["item"]["name"], "renamed.txt")
        garbage = crud.get_root_node(owner.id, "garbage")
        with self.assertRaises(HTTPException) as error:
            rename_file_or_folder(
                RenameRequest(item_id=garbage["id"], new_name="recycle"),
                owner,
            )
        self.assertEqual(error.exception.status_code, 400)
        mycloud = crud.get_root_node(owner.id, "mycloud")
        with self.assertRaises(HTTPException) as error:
            rename_file_or_folder(
                RenameRequest(item_id=mycloud["id"], new_name="my-files"),
                owner,
            )
        self.assertEqual(error.exception.status_code, 400)

    def test_deleted_folder_moves_contents_and_revokes_shares(self):
        owner = self.create_user("owner")
        recipient = self.create_user("recipient")
        create_folder(
            CreateFolderRequest(parent="mycloud", name="Archive"), owner
        )
        asyncio.run(
            upload_file(
                self.request_with_body(b"nested"),
                folder="mycloud/Archive",
                filename="nested.txt",
                user=owner,
            )
        )
        set_file_permission(
            PermissionRequest(
                path="mycloud/Archive",
                username=recipient.username,
                permission="read",
            ),
            owner,
        )

        move_file_to_garbage("mycloud/Archive", owner)

        self.assertEqual(list_files("sharewithme", recipient)["items"], [])
        garbage_contents = list_files("garbage/Archive", owner)["items"]
        self.assertEqual([item["name"] for item in garbage_contents], ["nested.txt"])
        self.assertEqual(
            (
                crud.STORAGE_ROOT
                / "owner"
                / "garbage"
                / "Archive"
                / "nested.txt"
            ).read_bytes(),
            b"nested",
        )

    def test_file_size_limit_is_enforced(self):
        owner = self.create_user("owner")
        with patch.object(storage, "MAX_FILE_SIZE", 3):
            with self.assertRaises(HTTPException) as error:
                asyncio.run(
                    upload_file(
                        self.request_with_body(b"four"),
                        folder="mycloud",
                        filename="too-large.txt",
                        user=owner,
                    )
                )
        self.assertEqual(error.exception.status_code, 413)
        self.assertEqual(list_files("mycloud", owner)["items"], [])

    def test_file_routes_are_registered(self):
        endpoints = {
            (route.path, method)
            for route in app.routes
            for method in getattr(route, "methods", set())
        }
        self.assertIn(("/files", "GET"), endpoints)
        self.assertIn(("/files/folders", "POST"), endpoints)
        self.assertIn(("/files/upload", "POST"), endpoints)
        self.assertIn(("/files/upload-folder", "POST"), endpoints)
        self.assertIn(("/files/content", "GET"), endpoints)
        self.assertIn(("/files/content", "PUT"), endpoints)
        self.assertIn(("/files/name", "PUT"), endpoints)
        self.assertIn(("/files/move", "PUT"), endpoints)
        self.assertIn(("/files/search", "GET"), endpoints)
        self.assertIn(("/files/permissions", "PUT"), endpoints)
        self.assertIn(("/files", "DELETE"), endpoints)
        self.assertIn(("/files/restore", "POST"), endpoints)
        self.assertIn(("/files/permanent", "DELETE"), endpoints)

    def test_http_api_requires_token_and_uploads_file(self):
        status, registration = asyncio.run(
            self.call_app(
                "POST",
                "/user/register",
                json.dumps(
                    {"username": "apiuser", "password": "test-password"}
                ).encode("utf-8"),
                content_type="application/json",
            )
        )
        self.assertEqual(status, 200)
        self.assertTrue(registration["status"])

        status, login_result = asyncio.run(
            self.call_app(
                "POST",
                "/user/login",
                json.dumps(
                    {"username": "apiuser", "password": "test-password"}
                ).encode("utf-8"),
                content_type="application/json",
            )
        )
        self.assertEqual(status, 200)
        token = login_result["access_token"]

        status, _ = asyncio.run(self.call_app("GET", "/files"))
        self.assertEqual(status, 401)
        status, listing = asyncio.run(
            self.call_app("GET", "/files?folder=mycloud", token=token)
        )
        self.assertEqual(status, 200)
        self.assertEqual(listing["items"], [])
        status, uploaded = asyncio.run(
            self.call_app(
                "POST",
                "/files/upload?folder=mycloud&filename=api.txt",
                body=b"uploaded over HTTP",
                token=token,
            )
        )
        self.assertEqual(status, 200)
        self.assertEqual(uploaded["item"]["name"], "api.txt")
        status, renamed = asyncio.run(
            self.call_app(
                "PUT",
                "/files/name",
                body=json.dumps(
                    {
                        "item_id": uploaded["item"]["id"],
                        "new_name": "renamed.txt",
                    }
                ).encode("utf-8"),
                token=token,
                content_type="application/json",
            )
        )
        self.assertEqual(status, 200)
        self.assertEqual(renamed["item"]["name"], "renamed.txt")
        status, content = asyncio.run(
            self.call_app(
                "GET",
                f"/files/content?file_id={uploaded['item']['id']}",
                token=token,
            )
        )
        self.assertEqual(status, 200)
        self.assertEqual(content, b"uploaded over HTTP")

        status, folder = asyncio.run(
            self.call_app(
                "POST",
                "/files/folders",
                json.dumps(
                    {"parent": "mycloud", "name": "Archive"}
                ).encode("utf-8"),
                token=token,
                content_type="application/json",
            )
        )
        self.assertEqual(status, 200)
        status, moved = asyncio.run(
            self.call_app(
                "PUT",
                "/files/move",
                json.dumps(
                    {
                        "item_id": uploaded["item"]["id"],
                        "destination_id": folder["item"]["id"],
                    }
                ).encode("utf-8"),
                token=token,
                content_type="application/json",
            )
        )
        self.assertEqual(status, 200)
        self.assertEqual(moved["item"]["id"], uploaded["item"]["id"])
        status, search = asyncio.run(
            self.call_app("GET", "/files/search?query=renamed", token=token)
        )
        self.assertEqual(status, 200)
        self.assertEqual(search["items"][0]["path"], "mycloud/Archive/renamed.txt")

        status, _ = asyncio.run(
            self.call_app(
                "DELETE",
                "/files?path=mycloud/Archive/renamed.txt",
                token=token,
            )
        )
        self.assertEqual(status, 200)
        status, restored = asyncio.run(
            self.call_app(
                "POST",
                "/files/restore",
                body=json.dumps({"item_id": uploaded["item"]["id"]}).encode("utf-8"),
                token=token,
                content_type="application/json",
            )
        )
        self.assertEqual(status, 200)
        self.assertEqual(restored["path"], "mycloud/Archive/renamed.txt")
        status, _ = asyncio.run(
            self.call_app(
                "DELETE",
                "/files?path=mycloud/Archive/renamed.txt",
                token=token,
            )
        )
        self.assertEqual(status, 200)
        status, deleted = asyncio.run(
            self.call_app(
                "DELETE",
                f"/files/permanent?item_id={uploaded['item']['id']}",
                token=token,
            )
        )
        self.assertEqual(status, 200)
        self.assertTrue(deleted["status"])


if __name__ == "__main__":
    unittest.main()
