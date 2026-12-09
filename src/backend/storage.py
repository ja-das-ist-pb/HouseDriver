import os
import re
import shutil
import stat
import tempfile
import zipfile
import zlib
from pathlib import Path
from typing import Optional

from fastapi import HTTPException, Request

if __package__:
    from . import crud
else:
    import crud


MAX_FILE_SIZE = 100 * 1024 * 1024
MAX_ARCHIVE_SIZE = 100 * 1024 * 1024
MAX_ARCHIVE_UNPACKED_SIZE = 500 * 1024 * 1024
MAX_ARCHIVE_ENTRIES = 1000
_USERNAME_PATTERN = re.compile(r"[A-Za-z0-9][A-Za-z0-9_-]{0,63}\Z")
_WINDOWS_RESERVED_NAMES = {
    "CON",
    "PRN",
    "AUX",
    "NUL",
    *(f"COM{number}" for number in range(1, 10)),
    *(f"LPT{number}" for number in range(1, 10)),
}


def valid_username(username: str) -> bool:
    return bool(_USERNAME_PATTERN.fullmatch(username))


def safe_component(value: str) -> str:
    if (
        not value
        or value in {".", ".."}
        or len(value.encode("utf-8")) > 255
        or value[-1] in {".", " "}
        or any(ord(character) < 32 for character in value)
        or any(character in '<>:"/\\|?*' for character in value)
    ):
        raise HTTPException(status_code=400, detail="Invalid file or folder name")
    if value.split(".", 1)[0].upper() in _WINDOWS_RESERVED_NAMES:
        raise HTTPException(status_code=400, detail="Invalid file or folder name")
    return value


def parse_path(value: str) -> tuple[str, ...]:
    if not value or value.startswith("/") or "\\" in value or "\x00" in value:
        raise HTTPException(status_code=400, detail="Invalid folder path")
    components = tuple(value.split("/"))
    if any(not component for component in components):
        raise HTTPException(status_code=400, detail="Invalid folder path")
    try:
        return tuple(safe_component(component) for component in components)
    except HTTPException as error:
        raise HTTPException(status_code=400, detail="Invalid folder path") from error


def parse_archive_path(value: str) -> tuple[str, ...]:
    if value.endswith("/"):
        value = value[:-1]
    return parse_path(value)


def user_storage_root(username: str) -> Path:
    if not valid_username(username):
        raise HTTPException(status_code=400, detail="Invalid account name")
    safe_component(username)
    root = crud.STORAGE_ROOT.resolve()
    candidate = (root / username).resolve()
    if (
        not candidate.is_relative_to(root)
        or candidate.parent != root
        or candidate.name.casefold() != username.casefold()
    ):
        raise HTTPException(status_code=400, detail="Invalid account storage path")
    return candidate


def storage_path(relative_path: str) -> Path:
    if not relative_path or "\\" in relative_path or relative_path.startswith("/"):
        raise HTTPException(status_code=500, detail="Invalid stored file path")
    parts = relative_path.split("/")
    if any(part in {"", ".", ".."} for part in parts):
        raise HTTPException(status_code=500, detail="Invalid stored file path")
    root = crud.STORAGE_ROOT.resolve()
    user_root = user_storage_root(parts[0])
    candidate = root.joinpath(*parts).resolve()
    if not candidate.is_relative_to(user_root):
        raise HTTPException(status_code=500, detail="Invalid stored file path")
    return candidate


async def stage_request_body(
    request: Request,
    destination: Path,
    max_size: int,
) -> tuple[Path, int]:
    destination.mkdir(parents=True, exist_ok=True)
    descriptor, temporary_name = tempfile.mkstemp(
        prefix=".upload-", dir=destination
    )
    temporary_path = Path(temporary_name)
    size = 0
    complete = False
    try:
        with os.fdopen(descriptor, "wb") as output:
            async for chunk in request.stream():
                size += len(chunk)
                if size > max_size:
                    raise HTTPException(
                        status_code=413, detail="Upload exceeds the size limit"
                    )
                output.write(chunk)
        complete = True
        return temporary_path, size
    finally:
        if not complete:
            temporary_path.unlink(missing_ok=True)


def extract_zip_safely(archive_path: Path, destination: Path) -> int:
    destination.mkdir(parents=True, exist_ok=True)
    kinds: dict[str, bool] = {}
    explicit_paths: set[str] = set()
    total_size = 0
    actual_total_size = 0

    try:
        with zipfile.ZipFile(archive_path) as archive:
            entries = archive.infolist()
            if len(entries) > MAX_ARCHIVE_ENTRIES:
                raise HTTPException(
                    status_code=413, detail="Folder archive has too many entries"
                )

            validated: list[tuple[zipfile.ZipInfo, tuple[str, ...], bool]] = []
            for entry in entries:
                if entry.flag_bits & 0x1:
                    raise HTTPException(
                        status_code=400, detail="Encrypted archives are not supported"
                    )
                is_directory = entry.is_dir()
                parts = parse_archive_path(entry.filename)
                mode = entry.external_attr >> 16
                if stat.S_ISLNK(mode):
                    raise HTTPException(
                        status_code=400, detail="Symbolic links are not allowed"
                    )
                key = "/".join(part.casefold() for part in parts)
                if key in explicit_paths:
                    raise HTTPException(
                        status_code=400, detail="Archive contains duplicate paths"
                    )
                if key in kinds and kinds[key] != is_directory:
                    raise HTTPException(
                        status_code=400,
                        detail="Archive path is both a file and a folder",
                    )
                explicit_paths.add(key)
                kinds[key] = is_directory
                for index in range(1, len(parts)):
                    parent_key = "/".join(
                        part.casefold() for part in parts[:index]
                    )
                    if kinds.get(parent_key) is False:
                        raise HTTPException(
                            status_code=400,
                            detail="Archive file cannot contain child entries",
                        )
                    kinds[parent_key] = True
                if not is_directory:
                    total_size += entry.file_size
                    if total_size > MAX_ARCHIVE_UNPACKED_SIZE:
                        raise HTTPException(
                            status_code=413,
                            detail="Unpacked folder exceeds the size limit",
                        )
                validated.append((entry, parts, is_directory))

            for entry, parts, is_directory in validated:
                target = destination.joinpath(*parts)
                if not target.resolve().is_relative_to(destination.resolve()):
                    raise HTTPException(
                        status_code=400, detail="Archive contains an invalid path"
                    )
                if is_directory:
                    target.mkdir(parents=True, exist_ok=True)
                    continue
                target.parent.mkdir(parents=True, exist_ok=True)
                actual_size = 0
                with archive.open(entry) as source, target.open("xb") as output:
                    while chunk := source.read(64 * 1024):
                        actual_size += len(chunk)
                        actual_total_size += len(chunk)
                        if actual_total_size > MAX_ARCHIVE_UNPACKED_SIZE:
                            raise HTTPException(
                                status_code=413,
                                detail="Unpacked folder exceeds the size limit",
                            )
                        output.write(chunk)
                if actual_size != entry.file_size:
                    raise HTTPException(
                        status_code=400, detail="Archive entry has an invalid size"
                    )
        return total_size
    except zipfile.BadZipFile as error:
        raise HTTPException(status_code=400, detail="Invalid ZIP archive") from error
    except (OSError, RuntimeError, NotImplementedError, zlib.error) as error:
        raise HTTPException(status_code=400, detail="Could not read ZIP archive") from error


def remove_staging(path: Optional[Path]) -> None:
    if path is not None and path.exists():
        if path.is_dir():
            shutil.rmtree(path)
        else:
            path.unlink()
