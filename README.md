# HouseDriver
A house driver for storing files at home.

## Backend

Install the backend runtime dependencies and start the API from the repository root:

```powershell
python -m pip install fastapi uvicorn
python -m uvicorn src.backend.main:app --host 127.0.0.1 --port 8000
```

The SQLite database is initialized automatically at `src/backend/database/app.db`.
The API provides:

| Method | Path | Request |
|---|---|---|
| POST | `/user/register` | `{"username":"demo","password":"password123"}` |
| POST | `/user/login` | `{"username":"demo","password":"password123"}` |
| PUT | `/files/move` | `{"item_id":"...","destination":"mycloud/Photos"}` |
| POST | `/files/restore` | `{"item_id":"..."}` |
| DELETE | `/files/permanent?item_id=...` | Permanently delete an item from garbage |
| GET | `/files/search?query=report` | Recursively search visible file and folder names |

The authentication endpoints return `status`, `information`, and `user` fields.
Passwords are stored as salted PBKDF2 hashes and are never included in the response.

The move endpoint accepts either a destination folder path or `destination_id`
(for shared folders with duplicate names), and only moves owned items within
`mycloud`. Search is case-insensitive and returns the matching item and its
location without including inaccessible files.

Restore an item from `garbage` with its ID using `POST /files/restore`; it
returns to its original folder and conflicts are reported rather than
overwritten. Permanently delete an item or folder (including its contents) with
`DELETE /files/permanent?item_id=...`. Both operations require an authenticated
owner, and permanent deletion cannot be undone.
