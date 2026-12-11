from pathlib import Path
from typing import Optional, Literal

from pydantic import BaseModel, Field


class Credentials(BaseModel):
    username: str = Field(min_length=1, max_length=64)
    password: str = Field(min_length=1, max_length=128)


class User(BaseModel):
    id: str
    username: str
    passwordHash: str
    role: Literal["user", "admin"] = "user"


class FileNode(BaseModel):
    id: str
    ownerId: str
    parentId: Optional[str] = None
    name: str
    isDirectory: bool
    size: int
    mimeType: Optional[str] = None
    storagePath: Path


class CreateFolderRequest(BaseModel):
    parent: Optional[str] = Field(
        default=None,
        max_length=1024,
        description="Destination folder path, such as mycloud/Photos.",
    )
    parent_id: Optional[str] = Field(
        default=None,
        description="Destination folder ID; use this for duplicate shared names.",
    )
    name: str = Field(
        min_length=1,
        max_length=255,
        description="New folder name.",
    )


class PermissionRequest(BaseModel):
    path: str = Field(
        min_length=1,
        max_length=1024,
        description="Owner-relative path under mycloud.",
    )
    username: str = Field(
        min_length=1,
        max_length=64,
        description="Username to grant or change access for.",
    )
    permission: Literal["read", "edit", "none", "inherit"] = Field(
        description=(
            "read permits listing and downloading; edit permits uploading into "
            "folders and replacing files; none blocks this item and inherited "
            "access; inherit removes this item's override and uses its parent "
            "permission."
        )
    )


class RenameRequest(BaseModel):
    item_id: str = Field(
        min_length=1,
        description="ID of the file or folder to rename.",
    )
    new_name: str = Field(
        min_length=1,
        max_length=255,
        description="New name for the file or folder.",
    )


class MoveRequest(BaseModel):
    item_id: str = Field(
        min_length=1,
        description="ID of the file or folder to move.",
    )
    destination: Optional[str] = Field(
        default=None,
        max_length=1024,
        description="Destination folder path, such as mycloud/Photos.",
    )
    destination_id: Optional[str] = Field(
        default=None,
        description="Destination folder ID; use this for duplicate shared names.",
    )


class FileItemRequest(BaseModel):
    item_id: str = Field(
        min_length=1,
        description="ID of the file or folder to restore.",
    )


class UserSummary(BaseModel):
    id: str
    username: str


class AuthResponse(BaseModel):
    status: bool
    information: str
    user: Optional[UserSummary] = None
    access_token: Optional[str] = None
    token_type: Optional[str] = None
    expires_in: Optional[int] = None


class FileItemResponse(BaseModel):
    id: str
    name: str
    type: Literal["file", "folder"]
    size: int
    mime_type: Optional[str] = None
    permission: Literal["owner", "read", "edit"]
    owner: str


class FileListResponse(BaseModel):
    folder: Optional[str] = None
    folder_id: Optional[str] = None
    items: list[FileItemResponse]


class FileSearchItemResponse(BaseModel):
    item: FileItemResponse
    path: str
    parent_id: Optional[str] = None


class FileSearchResponse(BaseModel):
    query: str
    items: list[FileSearchItemResponse]


class FileMutationResponse(BaseModel):
    status: bool
    item: Optional[FileItemResponse] = None
    information: Optional[str] = None
    path: Optional[str] = None
    username: Optional[str] = None
    permission: Optional[str] = None
    name: Optional[str] = None


class StatusResponse(BaseModel):
    status: bool
    information: str