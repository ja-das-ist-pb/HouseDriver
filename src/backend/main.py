import mimetypes
import os
import secrets
import shutil
import sqlite3
import tempfile
import time
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Optional
from uuid import uuid4

from fastapi import Depends, FastAPI, HTTPException, Request
from fastapi.responses import FileResponse
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

if __package__:
    from . import crud, storage, util
    from .model import (
        AuthResponse,
        CreateFolderRequest,
        Credentials,
        FileItemRequest,
        FileListResponse,
        FileMutationResponse,
        FileSearchResponse,
        MoveRequest,
        PermissionRequest,
        RenameRequest,
        StatusResponse,
        User,
    )
else:
    import crud
    import storage
    import util
    from model import (
        AuthResponse,
        CreateFolderRequest,
        Credentials,
        FileItemRequest,
        FileListResponse,
        FileMutationResponse,
        FileSearchResponse,
        MoveRequest,
        PermissionRequest,
        RenameRequest,
        StatusResponse,
        User,
    )


ACCESS_TOKEN_LIFETIME = 12 * 60 * 60
bearer_scheme = HTTPBearer(auto_error=False)


@asynccontextmanager
async def lifespan(_: FastAPI):
    crud.db_init()
    crud.initialize_all_user_storage()
    yield


app = FastAPI(
    title="HouseDriver API",
    description=(
        "File API with private-by-default user storage. File access is authorized "
        "by bearer tokens and app-level owner/share permissions."
    ),
    lifespan=lifespan,
)


def authenticated_user(
    credentials: Optional[HTTPAuthorizationCredentials] = Depends(bearer_scheme),
) -> User:
    if credentials is None or credentials.scheme.lower() != "bearer":
        raise HTTPException(
            status_code=401,
            detail="Bearer token required",
            headers={"WWW-Authenticate": "Bearer"},
        )
    user = crud.get_user_for_token(
        util.hash_access_token(credentials.credentials), int(time.time())
    )
    if user is None:
        raise HTTPException(
            status_code=401,
            detail="Invalid or expired bearer token",
            headers={"WWW-Authenticate": "Bearer"},
        )
    return user


def resolve_path(user: User, path: str) -> tuple[Optional[sqlite3.Row], str]:
    parts = storage.parse_path(path)
    root_name = parts[0]

    if root_name == "sharewithme":
        if len(parts) == 1:
            return None, "read"
        shared_roots = crud.list_direct_shares(user.id)
        node = next((row for row in shared_roots if row["name"] == parts[1]), None)
        if node is None:
            raise HTTPException(status_code=404, detail="File or folder not found")
        permission = crud.get_effective_permission(node["id"], user.id)
        if permission is None:
            raise HTTPException(status_code=404, detail="File or folder not found")
        for component in parts[2:]:
            node = crud.get_child(node["ownerId"], node["id"], component)
            if node is None:
                raise HTTPException(status_code=404, detail="File or folder not found")
            permission = crud.get_effective_permission(node["id"], user.id)
            if permission is None:
                raise HTTPException(status_code=404, detail="File or folder not found")
        return node, permission

    if root_name not in {"mycloud", "garbage"}:
        raise HTTPException(
            status_code=400,
            detail="Path must start with mycloud, sharewithme, or garbage",
        )
    node = crud.get_root_node(user.id, root_name)
    if node is None:
        raise HTTPException(status_code=404, detail="Folder not found")
    permission = "owner"
    for component in parts[1:]:
        node = crud.get_child(node["ownerId"], node["id"], component)
        if node is None:
            raise HTTPException(status_code=404, detail="File or folder not found")
        permission = crud.get_effective_permission(node["id"], user.id)
        if permission is None:
            raise HTTPException(status_code=404, detail="File or folder not found")
    return node, permission


def require_directory(node: Optional[sqlite3.Row]) -> sqlite3.Row:
    if node is None or not node["isDirectory"]:
        raise HTTPException(status_code=400, detail="Path is not a folder")
    return node


def resolve_folder_reference(
    user: User, path: Optional[str], node_id: Optional[str]
) -> tuple[sqlite3.Row, str]:
    if node_id is not None:
        if path is not None:
            raise HTTPException(
                status_code=400, detail="Pass either folder or folder_id, not both"
            )
        node = crud.get_node(node_id)
        if node is None:
            raise HTTPException(status_code=404, detail="Folder not found")
        permission = crud.get_effective_permission(node_id, user.id)
        if permission is None:
            raise HTTPException(status_code=404, detail="Folder not found")
    else:
        node, permission = resolve_path(
            user, "mycloud" if path is None else path
        )
    return require_directory(node), permission


def require_edit_permission(permission: str) -> None:
    if permission not in {"owner", "edit"}:
        raise HTTPException(status_code=403, detail="Edit permission required")


def require_writable_folder(node: sqlite3.Row, permission: str) -> None:
    require_edit_permission(permission)
    path_parts = node["storagePath"].split("/")
    if len(path_parts) > 1 and path_parts[1] == "garbage":
        raise HTTPException(status_code=403, detail="Garbage is read-only")


def public_node(node: sqlite3.Row, requesting_user_id: str) -> dict:
    permission = crud.get_effective_permission(node["id"], requesting_user_id)
    if permission is None:
        raise HTTPException(status_code=404, detail="File or folder not found")
    owner = crud.get_username(node["ownerId"])
    return {
        "id": node["id"],
        "name": node["name"],
        "type": "folder" if node["isDirectory"] else "file",
        "size": node["size"],
        "mime_type": node["mimeType"],
        "permission": permission,
        "owner": owner,
    }


def new_file_node(
    owner_id: str,
    parent_id: str,
    name: str,
    is_directory: bool,
    size: int,
    mime_type: Optional[str],
    path: Path,
) -> dict:
    return {
        "id": str(uuid4()),
        "ownerId": owner_id,
        "parentId": parent_id,
        "name": name,
        "isDirectory": is_directory,
        "size": size,
        "mimeType": mime_type,
        "storagePath": path.relative_to(crud.STORAGE_ROOT.resolve()).as_posix(),
    }


def zip_nodes(
    directory: Path,
    parent_id: str,
    owner_id: str,
    output: list[dict],
) -> None:
    children = sorted(directory.iterdir(), key=lambda entry: entry.name.casefold())
    for child in children:
        if child.is_dir():
            node = new_file_node(
                owner_id,
                parent_id,
                child.name,
                True,
                0,
                None,
                child,
            )
            output.append(node)
            zip_nodes(child, node["id"], owner_id, output)
        else:
            node = new_file_node(
                owner_id,
                parent_id,
                child.name,
                False,
                child.stat().st_size,
                mimetypes.guess_type(child.name)[0],
                child,
            )
            output.append(node)


@app.get("/apitest")
def root():
    return {"status": "backend working"}


@app.post("/user/register", response_model=AuthResponse)
def register(credentials: Credentials):
    username = credentials.username.strip()
    if not storage.valid_username(username):
        return {
            "status": False,
            "information": "Username must start with a letter or number and contain only letters, numbers, _ or -",
            "user": None,
        }

    user = User(
        id=str(uuid4()),
        username=username,
        passwordHash=util.hash_password(credentials.password),
    )
    if not crud.register_account(user):
        return {
            "status": False,
            "information": "Username already exists",
            "user": None,
        }
    crud.ensure_user_storage(user)
    return {
        "status": True,
        "information": "Registration successful",
        "user": {"id": user.id, "username": user.username},
    }


@app.post("/user/login", response_model=AuthResponse)
def login(credentials: Credentials):
    username = credentials.username.strip()
    user = crud.get_user(username)
    if user is None or not util.verify_password(
        credentials.password, user.passwordHash
    ):
        return {
            "status": False,
            "information": "Invalid username or password",
            "user": None,
        }

    crud.ensure_user_storage(user)
    access_token = secrets.token_urlsafe(32)
    expires_at = int(time.time()) + ACCESS_TOKEN_LIFETIME
    crud.create_access_token(
        util.hash_access_token(access_token), user.id, expires_at, int(time.time())
    )
    return {
        "status": True,
        "information": "Login successful",
        "user": {"id": user.id, "username": user.username},
        "access_token": access_token,
        "token_type": "bearer",
        "expires_in": ACCESS_TOKEN_LIFETIME,
    }


@app.post("/user/logout", response_model=StatusResponse)
def logout(
    credentials: Optional[HTTPAuthorizationCredentials] = Depends(bearer_scheme),
    user: User = Depends(authenticated_user),
):
    del user
    if credentials is None:
        raise HTTPException(status_code=401, detail="Bearer token required")
    crud.revoke_access_token(util.hash_access_token(credentials.credentials))
    return {"status": True, "information": "Logout successful"}


@app.get(
    "/files",
    response_model=FileListResponse,
    description=(
        "List a folder using a path such as mycloud/Photos or sharewithme. "
        "Use folder_id to disambiguate shared folders with the same name."
    ),
)
def list_files(
    folder: Optional[str] = None,
    user: User = Depends(authenticated_user),
    folder_id: Optional[str] = None,
):
    if folder is not None and folder_id is not None:
        raise HTTPException(
            status_code=400, detail="Pass either folder or folder_id, not both"
        )
    if folder_id is not None:
        node, _ = resolve_folder_reference(user, None, folder_id)
    else:
        folder = "mycloud" if folder is None else folder
        node, _ = resolve_path(user, folder)
    if node is None:
        children = crud.list_direct_shares(user.id)
    else:
        directory = require_directory(node)
        children = [
            child
            for child in crud.list_children(directory["ownerId"], directory["id"])
            if crud.get_effective_permission(child["id"], user.id) is not None
        ]
    return {
        "folder": folder if folder else None,
        "folder_id": folder_id,
        "items": [public_node(child, user.id) for child in children],
    }


@app.get(
    "/files/search",
    response_model=FileSearchResponse,
    description=(
        "Search file and folder names recursively across the caller's visible "
        "mycloud, garbage, and shared items. Matching is case-insensitive."
    ),
)
def search_files(
    query: str,
    user: User = Depends(authenticated_user),
):
    query = query.strip()
    if not query:
        raise HTTPException(status_code=400, detail="Search query is required")

    roots: list[tuple[sqlite3.Row, str]] = []
    for root_name in ("mycloud", "garbage"):
        root = crud.get_root_node(user.id, root_name)
        if root is not None:
            roots.append((root, root_name))
    for shared_root in crud.list_direct_shares(user.id):
        roots.append((shared_root, f"sharewithme/{shared_root['name']}"))

    matches = []
    pending = [(node, path) for node, path in roots]
    while pending:
        node, path = pending.pop()
        if query.casefold() in node["name"].casefold():
            parent_id = node["parentId"]
            if (
                parent_id is not None
                and crud.get_effective_permission(parent_id, user.id) is None
            ):
                parent_id = None
            matches.append(
                {
                    "item": public_node(node, user.id),
                    "path": path,
                    "parent_id": parent_id,
                }
            )
        if node["isDirectory"]:
            for child in crud.list_children(node["ownerId"], node["id"]):
                if crud.get_effective_permission(child["id"], user.id) is None:
                    continue
                pending.append((child, f"{path}/{child['name']}"))

    matches.sort(key=lambda result: result["path"].casefold())
    return {"query": query, "items": matches}


@app.post(
    "/files/folders",
    response_model=FileMutationResponse,
    description=(
        "Create an empty folder in mycloud or in a folder where the caller has "
        "edit permission. Use parent_id for shared folders with duplicate names."
    ),
)
def create_folder(
    request: CreateFolderRequest,
    user: User = Depends(authenticated_user),
):
    if request.parent is None and request.parent_id is None:
        raise HTTPException(
            status_code=400, detail="parent or parent_id is required"
        )
    parent, permission = resolve_folder_reference(
        user, request.parent, request.parent_id
    )
    require_writable_folder(parent, permission)
    name = storage.safe_component(request.name)
    if crud.get_child(parent["ownerId"], parent["id"], name) is not None:
        raise HTTPException(status_code=409, detail="A file or folder already exists")

    parent_path = storage.storage_path(parent["storagePath"])
    target_path = parent_path / name
    if target_path.exists():
        raise HTTPException(status_code=409, detail="A file or folder already exists")
    try:
        target_path.mkdir()
    except FileExistsError as error:
        raise HTTPException(
            status_code=409, detail="A file or folder already exists"
        ) from error
    persisted = False
    try:
        owner = crud.get_user_by_id(parent["ownerId"])
        if owner is None:
            raise HTTPException(
                status_code=500, detail="Folder owner no longer exists"
            )
        node = new_file_node(
            owner.id, parent["id"], name, True, 0, None, target_path
        )
        try:
            crud.create_file_node(node)
        except sqlite3.IntegrityError as error:
            raise HTTPException(
                status_code=409, detail="A file or folder already exists"
            ) from error
        persisted = True
    finally:
        if not persisted:
            target_path.rmdir()
    return {"status": True, "item": public_node(crud.get_node(node["id"]), user.id)}


@app.post(
    "/files/upload",
    response_model=FileMutationResponse,
    description=(
        "Upload one file as the raw request body. Pass filename and either folder "
        "or folder_id as query parameters. Maximum size: 100 MiB."
    ),
    openapi_extra={
        "requestBody": {
            "required": True,
            "content": {
                "application/octet-stream": {
                    "schema": {"type": "string", "format": "binary"}
                }
            },
        }
    },
)
async def upload_file(
    request: Request,
    folder: Optional[str] = None,
    folder_id: Optional[str] = None,
    filename: Optional[str] = None,
    user: User = Depends(authenticated_user),
):
    destination, permission = resolve_folder_reference(
        user, folder, folder_id
    )
    require_writable_folder(destination, permission)
    if filename is None:
        raise HTTPException(status_code=400, detail="filename is required")
    filename = storage.safe_component(filename)
    if crud.get_child(destination["ownerId"], destination["id"], filename) is not None:
        raise HTTPException(status_code=409, detail="A file or folder already exists")

    destination_path = storage.storage_path(destination["storagePath"])
    target_path = destination_path / filename
    if target_path.exists():
        raise HTTPException(status_code=409, detail="A file or folder already exists")
    temporary_path, size = await storage.stage_request_body(
        request, destination_path, storage.MAX_FILE_SIZE
    )
    file_created = False
    try:
        with temporary_path.open("rb") as source:
            with target_path.open("xb") as output:
                file_created = True
                shutil.copyfileobj(source, output, length=64 * 1024)
    except FileExistsError as error:
        raise HTTPException(
            status_code=409, detail="A file or folder already exists"
        ) from error
    except OSError:
        if file_created:
            target_path.unlink(missing_ok=True)
        raise
    persisted = False
    try:
        owner = crud.get_user_by_id(destination["ownerId"])
        if owner is None:
            raise HTTPException(status_code=500, detail="File owner no longer exists")
        node = new_file_node(
            owner.id,
            destination["id"],
            filename,
            False,
            size,
            mimetypes.guess_type(filename)[0],
            target_path,
        )
        try:
            crud.create_file_node(node)
        except sqlite3.IntegrityError as error:
            raise HTTPException(
                status_code=409, detail="A file or folder already exists"
            ) from error
        persisted = True
    finally:
        temporary_path.unlink(missing_ok=True)
        if not persisted:
            target_path.unlink(missing_ok=True)
    return {"status": True, "item": public_node(crud.get_node(node["id"]), user.id)}


@app.post(
    "/files/upload-folder",
    response_model=FileMutationResponse,
    description=(
        "Upload a local folder as a ZIP request body. Pass name and either "
        "destination or destination_id as query parameters. Archive entries are "
        "relative to the new folder; ZIP size is limited to 100 MiB and extracted "
        "size to 500 MiB."
    ),
    openapi_extra={
        "requestBody": {
            "required": True,
            "content": {
                "application/zip": {
                    "schema": {"type": "string", "format": "binary"}
                }
            },
        }
    },
)
async def upload_folder(
    request: Request,
    destination: Optional[str] = None,
    destination_id: Optional[str] = None,
    name: Optional[str] = None,
    user: User = Depends(authenticated_user),
):
    parent, permission = resolve_folder_reference(
        user, destination, destination_id
    )
    require_writable_folder(parent, permission)
    if name is None:
        raise HTTPException(status_code=400, detail="name is required")
    name = storage.safe_component(name)
    if crud.get_child(parent["ownerId"], parent["id"], name) is not None:
        raise HTTPException(status_code=409, detail="A file or folder already exists")

    parent_path = storage.storage_path(parent["storagePath"])
    target_path = parent_path / name
    if target_path.exists():
        raise HTTPException(status_code=409, detail="A file or folder already exists")
    owner = crud.get_user_by_id(parent["ownerId"])
    if owner is None:
        raise HTTPException(status_code=500, detail="Folder owner no longer exists")

    archive_path, _ = await storage.stage_request_body(
        request, parent_path, storage.MAX_ARCHIVE_SIZE
    )
    staging_root: Optional[Path] = None
    target_created = False
    try:
        staging_root = Path(
            tempfile.mkdtemp(dir=storage.user_storage_root(owner.username))
        )
        staging_contents = staging_root / "contents"
        storage.extract_zip_safely(archive_path, staging_contents)
        try:
            target_path.mkdir()
            target_created = True
        except FileExistsError as error:
            raise HTTPException(
                status_code=409, detail="A file or folder already exists"
            ) from error
        for child in staging_contents.iterdir():
            os.replace(child, target_path / child.name)
        root_node = new_file_node(
            owner.id, parent["id"], name, True, 0, None, target_path
        )
        nodes = [root_node]
        zip_nodes(
            target_path,
            root_node["id"],
            owner.id,
            nodes,
        )
        try:
            crud.create_file_nodes(nodes)
            target_created = False
        except sqlite3.Error as error:
            shutil.rmtree(target_path)
            target_created = False
            if isinstance(error, sqlite3.IntegrityError):
                raise HTTPException(
                    status_code=409, detail="A file or folder already exists"
                ) from error
            raise
    except OSError:
        if target_created:
            shutil.rmtree(target_path)
        raise
    finally:
        archive_path.unlink(missing_ok=True)
        if staging_root is not None:
            storage.remove_staging(staging_root)
    return {"status": True, "item": public_node(crud.get_node(root_node["id"]), user.id)}


@app.get(
    "/files/content",
    response_class=FileResponse,
    description=(
        "Download a file by file_id. Requires owner, read, or edit permission."
    ),
)
def download_file(
    file_id: str,
    user: User = Depends(authenticated_user),
):
    node = crud.get_node(file_id)
    if node is None or node["isDirectory"]:
        raise HTTPException(status_code=404, detail="File not found")
    if crud.get_effective_permission(file_id, user.id) is None:
        raise HTTPException(status_code=404, detail="File not found")
    path = storage.storage_path(node["storagePath"])
    if not path.is_file():
        raise HTTPException(status_code=404, detail="Stored file not found")
    return FileResponse(
        path,
        filename=node["name"],
        media_type=node["mimeType"] or "application/octet-stream",
    )


@app.put(
    "/files/content",
    response_model=FileMutationResponse,
    description=(
        "Replace a file's contents using a raw request body and file_id query "
        "parameter. Requires owner or edit permission; maximum size is 100 MiB."
    ),
    openapi_extra={
        "requestBody": {
            "required": True,
            "content": {
                "application/octet-stream": {
                    "schema": {"type": "string", "format": "binary"}
                }
            },
        }
    },
)
async def replace_file_content(
    request: Request,
    file_id: Optional[str] = None,
    user: User = Depends(authenticated_user),
):
    if file_id is None:
        raise HTTPException(status_code=400, detail="file_id is required")
    node = crud.get_node(file_id)
    if node is None or node["isDirectory"]:
        raise HTTPException(status_code=404, detail="File not found")
    permission = crud.get_effective_permission(file_id, user.id)
    if permission not in {"owner", "edit"}:
        raise HTTPException(status_code=403, detail="Edit permission required")
    target_path = storage.storage_path(node["storagePath"])
    if not target_path.is_file():
        raise HTTPException(status_code=404, detail="Stored file not found")

    temporary_path, size = await storage.stage_request_body(
        request, target_path.parent, storage.MAX_FILE_SIZE
    )
    backup_path: Optional[Path] = None
    try:
        descriptor, backup_name = tempfile.mkstemp(
            prefix=".backup-", dir=target_path.parent
        )
        os.close(descriptor)
        backup_path = Path(backup_name)
        backup_path.unlink()
        os.replace(target_path, backup_path)
        try:
            os.replace(temporary_path, target_path)
            crud.update_file_node(
                node["id"], size, mimetypes.guess_type(node["name"])[0]
            )
        except (OSError, sqlite3.Error):
            target_path.unlink(missing_ok=True)
            os.replace(backup_path, target_path)
            backup_path = None
            raise
        backup_path.unlink()
        backup_path = None
    finally:
        temporary_path.unlink(missing_ok=True)
        if backup_path is not None and backup_path.exists() and not target_path.exists():
            os.replace(backup_path, target_path)
    return {"status": True, "item": public_node(crud.get_node(node["id"]), user.id)}


@app.put(
    "/files/name",
    response_model=FileMutationResponse,
    description=(
        "Rename an owned item or an item with edit permission. The item's ID "
        "does not change; folder contents keep their relative structure."
    ),
)
def rename_file_or_folder(
    request: RenameRequest,
    user: User = Depends(authenticated_user),
):
    node = crud.get_node(request.item_id)
    if node is None:
        raise HTTPException(status_code=404, detail="File or folder not found")
    if node["parentId"] is None:
        raise HTTPException(status_code=400, detail="Storage root folders cannot be renamed")
    permission = crud.get_effective_permission(node["id"], user.id)
    require_edit_permission(permission or "")
    if node["storagePath"].split("/")[1:2] == ["garbage"]:
        raise HTTPException(status_code=403, detail="Garbage is read-only")

    new_name = storage.safe_component(request.new_name)
    if new_name == node["name"]:
        return {
            "status": True,
            "item": public_node(node, user.id),
            "information": "Name unchanged",
        }

    source_path = storage.storage_path(node["storagePath"])
    if not source_path.exists():
        raise HTTPException(status_code=404, detail="Stored file or folder not found")
    target_path = source_path.with_name(new_name)
    case_only_rename = source_path.name.casefold() == new_name.casefold()
    if target_path.exists():
        is_same_path = case_only_rename and os.path.samefile(
            source_path, target_path
        )
        if not is_same_path:
            raise HTTPException(
                status_code=409, detail="A file or folder already exists"
            )

    subtree = crud.get_subtree(node["id"])
    storage_paths = {}
    for child in subtree:
        old_path = storage.storage_path(child["storagePath"])
        relative_path = old_path.relative_to(source_path)
        new_path = target_path / relative_path
        storage_paths[child["id"]] = new_path.relative_to(
            crud.STORAGE_ROOT.resolve()
        ).as_posix()

    moved_to_temporary = False
    temporary_path = source_path
    if case_only_rename:
        temporary_path = source_path.with_name(f".rename-{uuid4().hex}")
        if temporary_path.exists():
            raise HTTPException(status_code=409, detail="Temporary rename path exists")
        os.replace(source_path, temporary_path)
        moved_to_temporary = True

    try:
        os.replace(temporary_path, target_path)
    except OSError:
        if moved_to_temporary:
            os.replace(temporary_path, source_path)
        raise

    try:
        crud.rename_file_node(node["id"], new_name, storage_paths)
    except sqlite3.IntegrityError as error:
        os.replace(target_path, source_path)
        raise HTTPException(
            status_code=409, detail="A file or folder already exists"
        ) from error
    except sqlite3.Error:
        os.replace(target_path, source_path)
        raise

    renamed_node = crud.get_node(node["id"])
    return {"status": True, "item": public_node(renamed_node, user.id)}


@app.put(
    "/files/move",
    response_model=FileMutationResponse,
    description=(
        "Move an owned item within mycloud. Pass destination or destination_id "
        "to identify the destination folder; folder contents keep their structure."
    ),
)
def move_file_or_folder(
    request: MoveRequest,
    user: User = Depends(authenticated_user),
):
    if request.destination is None and request.destination_id is None:
        raise HTTPException(
            status_code=400,
            detail="destination or destination_id is required",
        )
    node = crud.get_node(request.item_id)
    if node is None:
        raise HTTPException(status_code=404, detail="File or folder not found")
    if node["parentId"] is None:
        raise HTTPException(status_code=400, detail="Storage root folders cannot be moved")
    if node["ownerId"] != user.id:
        raise HTTPException(status_code=403, detail="Only the owner can move an item")
    if node["storagePath"].split("/")[1:2] != ["mycloud"]:
        raise HTTPException(status_code=403, detail="Only items inside mycloud can be moved")

    destination, _ = resolve_folder_reference(
        user, request.destination, request.destination_id
    )
    if destination["ownerId"] != user.id:
        raise HTTPException(
            status_code=400,
            detail="Destination folder must belong to the item owner",
        )
    if destination["storagePath"].split("/")[1:2] != ["mycloud"]:
        raise HTTPException(status_code=403, detail="Destination must be inside mycloud")
    subtree = crud.get_subtree(node["id"])
    subtree_ids = {child["id"] for child in subtree}
    if destination["id"] in subtree_ids:
        raise HTTPException(
            status_code=400, detail="Cannot move a folder into itself or its contents"
        )
    if node["parentId"] == destination["id"]:
        return {
            "status": True,
            "item": public_node(node, user.id),
            "information": "Item is already in the destination folder",
        }

    source_path = storage.storage_path(node["storagePath"])
    if not source_path.exists():
        raise HTTPException(status_code=404, detail="Stored file or folder not found")
    destination_path = storage.storage_path(destination["storagePath"])
    target_path = destination_path / node["name"]
    if (
        crud.get_child(user.id, destination["id"], node["name"]) is not None
        or target_path.exists()
    ):
        raise HTTPException(status_code=409, detail="A file or folder already exists")

    storage_paths = {}
    for child in subtree:
        old_path = storage.storage_path(child["storagePath"])
        relative_path = old_path.relative_to(source_path)
        new_path = target_path / relative_path
        storage_paths[child["id"]] = new_path.relative_to(
            crud.STORAGE_ROOT.resolve()
        ).as_posix()

    os.replace(source_path, target_path)
    try:
        crud.move_file_node(node["id"], destination["id"], storage_paths)
    except sqlite3.IntegrityError as error:
        os.replace(target_path, source_path)
        raise HTTPException(
            status_code=409, detail="A file or folder already exists"
        ) from error
    except sqlite3.Error:
        os.replace(target_path, source_path)
        raise

    return {
        "status": True,
        "item": public_node(crud.get_node(node["id"]), user.id),
    }


@app.put(
    "/files/permissions",
    response_model=FileMutationResponse,
    description=(
        "Only the owner can change a file or folder's sharing. Folder permissions "
        "inherit through descendants. `none` blocks inherited access; `inherit` "
        "removes the direct override. `edit` permits adding files and folders or "
        "replacing file contents; only the owner can change sharing or move items "
        "to garbage."
    ),
)
def set_file_permission(
    request: PermissionRequest,
    user: User = Depends(authenticated_user),
):
    parts = storage.parse_path(request.path)
    if parts[0] != "mycloud":
        raise HTTPException(
            status_code=400, detail="Only items in mycloud can be shared"
        )
    node, _ = resolve_path(user, request.path)
    if node is None or node["ownerId"] != user.id:
        raise HTTPException(status_code=403, detail="Only the owner can change sharing")
    recipient = crud.get_user(request.username.strip())
    if recipient is None:
        raise HTTPException(status_code=404, detail="Recipient account not found")
    if recipient.id == user.id:
        raise HTTPException(status_code=400, detail="Cannot share an item with yourself")

    permission = None if request.permission == "inherit" else request.permission
    crud.set_share(node["id"], recipient.id, permission)
    return {
        "status": True,
        "information": "Permission updated",
        "path": request.path,
        "username": recipient.username,
        "permission": request.permission,
    }


@app.delete(
    "/files",
    response_model=FileMutationResponse,
    description=(
        "Move an owned item under mycloud to garbage. Only the owner can do this; "
        "garbage is read-only and existing shares on the moved subtree are revoked."
    ),
)
def move_file_to_garbage(
    path: str,
    user: User = Depends(authenticated_user),
):
    parts = storage.parse_path(path)
    if parts[0] != "mycloud" or len(parts) == 1:
        raise HTTPException(
            status_code=400, detail="Only items inside mycloud can be moved to garbage"
        )
    node, _ = resolve_path(user, path)
    if node is None or node["ownerId"] != user.id:
        raise HTTPException(status_code=403, detail="Only the owner can delete an item")
    source_path = storage.storage_path(node["storagePath"])
    if not source_path.exists():
        raise HTTPException(status_code=404, detail="Stored file or folder not found")
    garbage = crud.get_root_node(user.id, "garbage")
    if garbage is None:
        raise HTTPException(status_code=500, detail="Garbage folder is not initialized")
    garbage_path = storage.storage_path(garbage["storagePath"])

    target_name = node["name"]
    suffix = Path(target_name).suffix if not node["isDirectory"] else ""
    base_name = target_name[: -len(suffix)] if suffix else target_name
    counter = 1
    while (
        crud.get_child(user.id, garbage["id"], target_name) is not None
        or (garbage_path / target_name).exists()
    ):
        target_name = f"{base_name} ({counter}){suffix}"
        counter += 1

    target_path = garbage_path / target_name
    subtree = crud.get_subtree(node["id"])
    storage_paths = {}
    for child in subtree:
        old_path = storage.storage_path(child["storagePath"])
        relative_path = old_path.relative_to(source_path)
        new_path = target_path / relative_path
        storage_paths[child["id"]] = new_path.relative_to(
            crud.STORAGE_ROOT.resolve()
        ).as_posix()

    os.replace(source_path, target_path)
    try:
        crud.move_subtree_to_garbage(node["id"], garbage["id"], storage_paths)
    except sqlite3.Error:
        os.replace(target_path, source_path)
        raise
    return {
        "status": True,
        "information": "Item moved to garbage",
        "name": target_name,
    }


@app.post(
    "/files/restore",
    response_model=FileMutationResponse,
    description=(
        "Restore an item from garbage to its original folder. Only the owner can "
        "restore top-level trashed items; the original folder must still exist."
    ),
)
def restore_file_from_garbage(
    request: FileItemRequest,
    user: User = Depends(authenticated_user),
):
    node = crud.get_node(request.item_id)
    if node is None:
        raise HTTPException(status_code=404, detail="File or folder not found")
    if node["ownerId"] != user.id:
        raise HTTPException(
            status_code=403, detail="Only the owner can restore an item"
        )

    garbage = crud.get_root_node(user.id, "garbage")
    if garbage is None:
        raise HTTPException(status_code=500, detail="Garbage folder is not initialized")
    if node["parentId"] != garbage["id"]:
        raise HTTPException(
            status_code=400, detail="Only top-level items in garbage can be restored"
        )
    original_parent_id = node["originalParentId"]
    if original_parent_id is None:
        raise HTTPException(
            status_code=409, detail="Original location is not available for this item"
        )
    original_parent = crud.get_node(original_parent_id)
    if (
        original_parent is None
        or original_parent["ownerId"] != user.id
        or not original_parent["isDirectory"]
        or original_parent["storagePath"].split("/")[1:2] != ["mycloud"]
    ):
        raise HTTPException(
            status_code=409,
            detail="Original folder is unavailable; restore its parent first",
        )

    source_path = storage.storage_path(node["storagePath"])
    if not source_path.exists():
        raise HTTPException(status_code=404, detail="Stored file or folder not found")
    destination_path = storage.storage_path(original_parent["storagePath"])
    target_path = destination_path / node["name"]
    if (
        crud.get_child(user.id, original_parent["id"], node["name"]) is not None
        or target_path.exists()
        or target_path.is_symlink()
    ):
        raise HTTPException(status_code=409, detail="A file or folder already exists")

    subtree = crud.get_subtree(node["id"])
    storage_paths = {}
    for child in subtree:
        old_path = storage.storage_path(child["storagePath"])
        relative_path = old_path.relative_to(source_path)
        new_path = target_path / relative_path
        storage_paths[child["id"]] = new_path.relative_to(
            crud.STORAGE_ROOT.resolve()
        ).as_posix()

    os.replace(source_path, target_path)
    try:
        crud.restore_file_node(node["id"], original_parent["id"], storage_paths)
    except sqlite3.IntegrityError as error:
        os.replace(target_path, source_path)
        raise HTTPException(
            status_code=409, detail="A file or folder already exists"
        ) from error
    except sqlite3.Error:
        os.replace(target_path, source_path)
        raise

    restored_path = target_path.relative_to(
        storage.user_storage_root(user.username)
    ).as_posix()
    return {
        "status": True,
        "information": "Item restored",
        "item": public_node(crud.get_node(node["id"]), user.id),
        "path": restored_path,
    }


@app.delete(
    "/files/permanent",
    response_model=FileMutationResponse,
    description=(
        "Permanently delete an owned file or folder from garbage, including all "
        "of its contents. This operation cannot be undone."
    ),
)
def permanently_delete_from_garbage(
    item_id: str,
    user: User = Depends(authenticated_user),
):
    node = crud.get_node(item_id)
    if node is None:
        raise HTTPException(status_code=404, detail="File or folder not found")
    if node["ownerId"] != user.id:
        raise HTTPException(
            status_code=403, detail="Only the owner can permanently delete an item"
        )

    garbage = crud.get_root_node(user.id, "garbage")
    if garbage is None:
        raise HTTPException(status_code=500, detail="Garbage folder is not initialized")
    garbage_nodes = crud.get_subtree(garbage["id"])
    if node["id"] == garbage["id"] or not any(
        garbage_node["id"] == node["id"] for garbage_node in garbage_nodes
    ):
        raise HTTPException(
            status_code=400,
            detail="Only items inside garbage can be permanently deleted",
        )

    source_path = storage.storage_path(node["storagePath"])
    if not source_path.exists():
        raise HTTPException(status_code=404, detail="Stored file or folder not found")
    garbage_path = storage.storage_path(garbage["storagePath"])
    if not source_path.is_relative_to(garbage_path):
        raise HTTPException(
            status_code=400,
            detail="Only items inside garbage can be permanently deleted",
        )

    temporary_path = source_path.with_name(f".permanent-delete-{uuid4().hex}")
    os.replace(source_path, temporary_path)
    try:
        crud.permanently_delete_subtree(node["id"])
    except sqlite3.Error:
        os.replace(temporary_path, source_path)
        raise

    try:
        if temporary_path.is_dir() and not temporary_path.is_symlink():
            shutil.rmtree(temporary_path)
        else:
            temporary_path.unlink()
    except OSError as error:
        raise HTTPException(
            status_code=500,
            detail="The item was removed from the database but stored data could not be deleted",
        ) from error
    return {
        "status": True,
        "information": "Item permanently deleted",
        "name": node["name"],
    }
