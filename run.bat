@echo off
rem Prints how to start Watchtower on this computer. The full steps, including the secret
rem SSH_CIPHER_KEY that the backend needs, are in README.md, section "Run it on your computer".
echo Watchtower - how to start it locally (details: README.md)
echo 1. Database: nothing to start. gradlew bootRun makes the folder backend\data and the SQLite file in it
echo 2. Backend: set SSH_CIPHER_KEY (32+ characters), then cd backend and run .\gradlew bootRun
echo 3. Frontend: cd frontend, then npm install, then npm run dev
echo 4. Open http://localhost:5173 (this exact address: the backend accepts no other page address)
echo 5. The first Sys.Admin password is written to backend\data\initial-admin-password.txt
pause
