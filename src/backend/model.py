from pydantic import BaseModel, Field
from pathlib import Path
from typing import Optional, Literal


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
    mimeType: str
    storagePath: Path