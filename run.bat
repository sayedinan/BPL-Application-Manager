@echo off
rem Prints how to start Watchtower on this computer. The full steps, including the secret
rem SSH_CIPHER_KEY that the backend needs, are in README.md, section "Run it on your computer".
echo Watchtower - how to start it locally (details: README.md)
echo 1. Database: nothing to start. The backend makes the SQLite file backend\data\bpl.db, but the folder
echo    backend\data must exist first (a fresh clone does not have it): mkdir backend\data
echo 2. Backend: set SSH_CIPHER_KEY (32+ characters), then cd backend and run .\gradlew bootRun
echo 3. Frontend: cd frontend, then npm install, then npm run dev
echo 4. Open http://localhost:5173 (this exact address: the backend accepts no other page address)
echo 5. The first Sys.Admin password is written to backend\data\initial-admin-password.txt
pause
