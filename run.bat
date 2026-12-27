@echo off
rem Starts Watchtower on this computer: the backend and the frontend, each in its own window.
rem SSH_CIPHER_KEY is asked for and never saved, because this file is tracked in Git.
rem Details: README.md, section "Run it on your computer".
setlocal EnableDelayedExpansion

rem The live connection only accepts pages opened from port 5173.
call :port_in_use 5173
if not errorlevel 1 (
    echo Port 5173 is already in use. Is Watchtower already running? Close it, then try again.
    goto :failed
)

if not defined SSH_CIPHER_KEY (
    echo Enter SSH_CIPHER_KEY, at least 32 characters. Use the same key every time:
    echo with a different one, saved SSH passwords and health API keys cannot be read.
    set /p "SSH_CIPHER_KEY=Key: "
)
if "!SSH_CIPHER_KEY:~31,1!"=="" (
    echo SSH_CIPHER_KEY must be at least 32 characters.
    goto :failed
)

rem The backend and vite.config.ts both read SERVER_PORT.
if not defined SERVER_PORT (
    for /L %%P in (8089,-1,8080) do (
        call :port_in_use %%P
        if errorlevel 1 set "SERVER_PORT=%%P"
    )
)
if not defined SERVER_PORT (
    echo Ports 8080 to 8089 are all in use. Set SERVER_PORT to a free port, then try again.
    goto :failed
)

if not exist "%~dp0frontend\node_modules" (
    echo Installing the frontend packages...
    pushd "%~dp0frontend"
    call npm ci
    if errorlevel 1 goto :failed
    popd
)

rem A copy of the live database in the project folder is used when there is one.
rem The path is relative to the backend folder.
if not defined DB_PATH if exist "%~dp0watchtower-live.db" set "DB_PATH=../watchtower-live.db"
if defined DB_PATH echo Database: !DB_PATH!

echo Starting the backend on port !SERVER_PORT!. The first start can take a few minutes...
start "Watchtower backend" /D "%~dp0backend" cmd /k .\gradlew.bat bootRun

for /L %%I in (1,1,150) do (
    curl -sf -o nul "http://localhost:!SERVER_PORT!/actuator/health" && goto :backend_ready
    rem A 2 second pause; "timeout" fails when input is redirected.
    ping -n 3 127.0.0.1 >nul
)
echo The backend did not start. Read the error in the "Watchtower backend" window.
goto :failed

:backend_ready
start "Watchtower frontend" /D "%~dp0frontend" cmd /k npm run dev -- --open
echo Watchtower is starting at http://localhost:5173
echo To stop it, press Ctrl+C in the backend and frontend windows.
exit /b 0

:failed
pause
exit /b 1

:port_in_use
netstat -an | findstr /R /C:":%1 .*LISTENING" >nul
exit /b %errorlevel%
