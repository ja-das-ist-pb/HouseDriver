# HomeDrive Login / Signup Mock Backend

This is a **local test backend** so the Java Swing frontend can test Login and Signup without waiting for the teammate's real backend.

It uses only Python's standard library. No `pip install` is needed. The first run creates `test_users.db` automatically beside `mock_backend.py`.

> Important: this is a mock for local development, not the team's production backend. The request field names below are provisional and must be reconciled with the backend teammate's final `User` definition.

## Temporary API contract

Base URL: `http://localhost:8080`

| Method | Path | Request JSON |
|---|---|---|
| POST | `/user/register` | `{"username":"demo","password":"123456"}` |
| POST | `/user/login` | `{"username":"demo","password":"123456"}` |
| GET | `/health` | No body |

Signup and Login return the agreed top-level response shape:

```json
{
  "status": true,
  "information": "Registration successful",
  "user": {
    "id": 1,
    "username": "demo"
  }
}
```

For a business-rule failure (such as duplicate username or wrong password), the mock returns HTTP 200 with `status: false` and a message in `information`. Invalid JSON / invalid field types return HTTP 400. This makes it easy for the frontend to parse normal signup/login success and failure responses.

## Run on Windows

1. Extract the ZIP file.
2. Open PowerShell in the extracted `homedrive_mock_backend` folder.
3. Check that Python is installed:

   ```powershell
   py --version
   ```

4. Start the mock server:

   ```powershell
   py mock_backend.py
   ```

5. Keep that PowerShell window open while testing the Java application. Stop the server with `Ctrl+C`.

If `py` is not recognized, try `python --version` and `python mock_backend.py`. If port 8080 is already in use, run `$env:HOMEDRIVE_PORT=18080; py mock_backend.py` and update the Java endpoints to use port `18080`.

## Point the Java frontend to this mock backend

Use these temporary endpoints in the frontend:

```java
private static final String SIGNUP_ENDPOINT = "http://localhost:8080/user/register";
private static final String LOGIN_ENDPOINT  = "http://localhost:8080/user/login";
```

The JSON body for this mock must contain `username` and `password`. Do **not** send `confirmblock` / confirm password; that is frontend-only validation.

## Test scenarios

1. Register a new username: should succeed.
2. Register the same username again: should return `status: false`, `information: "Username already exists"`.
3. Login using the registered username and correct password: should succeed.
4. Login using a wrong password: should return `status: false`.
5. Login using a username that does not exist: should return `status: false`.

A small PowerShell test script is included as `test_api.ps1`.

## Reset the local test database

1. Stop the server with `Ctrl+C`.
2. Delete `test_users.db` in the folder.
3. Run `py mock_backend.py` again. It will create an empty database.

The mock stores password hashes rather than plaintext passwords. Still, use test-only credentials and never real account passwords.
