from contextlib import asynccontextmanager
from uuid import uuid4

from fastapi import FastAPI

if __package__:
    from . import crud, util
    from .model import Credentials, User
else:
    import crud
    import util
    from model import Credentials, User


@asynccontextmanager
async def lifespan(_: FastAPI):
    crud.db_init()
    yield


app = FastAPI(lifespan=lifespan)


@app.get("/apitest")
def root():
    return {"status": "backend working"}


@app.post("/user/register")
def register(credentials: Credentials):
    username = credentials.username.strip()
    if not username:
        return {
            "status": False,
            "information": "Username and password are required",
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

    return {
        "status": True,
        "information": "Registration successful",
        "user": {"id": user.id, "username": user.username},
    }


@app.post("/user/login")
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

    return {
        "status": True,
        "information": "Login successful",
        "user": {"id": user.id, "username": user.username},
    }
