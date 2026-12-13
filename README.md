# HouseDriver

## Download the frontend

Download and run the Windows installer:

[Download HouseDriver-Setup.exe](https://github.com/ja-das-ist-pb/HouseDriver/releases/latest/download/HouseDriver-Setup.exe)

The installer lets you choose where to install the frontend and creates a desktop shortcut. Start the backend below before opening HouseDriver.
The download becomes available after a versioned tag, such as `v1.0.0`, is pushed to GitHub.

## Run the backend on Windows

The backend runs in a PowerShell terminal. Download the repository source using **Code > Download ZIP** and extract it, or clone the repository. Install Python first, then open PowerShell in the extracted repository folder and run:

```powershell
py -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
New-Item -ItemType Directory -Force -Path "src\backend\database", "src\backend\root" | Out-Null
.\.venv\Scripts\python.exe -m uvicorn src.backend.main:app --host 127.0.0.1 --port 8000
```

Keep the terminal open while using the frontend; press `Ctrl+C` to stop the backend. On first startup, the backend initializes `src\backend\database\app.db`. It creates each user's folders under `src\backend\root` when the user registers. Do not create an empty `app.db` manually.
