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

Both endpoints return `status`, `information`, and `user` fields. Passwords are
stored as salted PBKDF2 hashes and are never included in the response.
