#!/bin/bash
# Starts Watchtower on this computer: the backend and the frontend, both in this terminal.
# SSH_CIPHER_KEY is asked for and never saved, because this file is tracked in Git.
# Details: README.md, section "Run it on your computer".
set -euo pipefail
cd "$(dirname "$0")"

fail() {
    echo "$1" >&2
    exit 1
}

port_in_use() {
    (exec 3<>"/dev/tcp/localhost/$1") 2>/dev/null
}

# The live connection only accepts pages opened from port 5173.
if port_in_use 5173; then
    fail "Port 5173 is already in use. Is Watchtower already running? Close it, then try again."
fi

if [ -z "${SSH_CIPHER_KEY:-}" ]; then
    echo "Enter SSH_CIPHER_KEY, at least 32 characters. Use the same key every time:"
    echo "with a different one, saved SSH passwords and health API keys cannot be read."
    read -r -p "Key: " SSH_CIPHER_KEY
fi
[ "${#SSH_CIPHER_KEY}" -ge 32 ] || fail "SSH_CIPHER_KEY must be at least 32 characters."
export SSH_CIPHER_KEY

# The backend and vite.config.ts both read SERVER_PORT.
if [ -z "${SERVER_PORT:-}" ]; then
    for port in {8080..8089}; do
        if ! port_in_use "$port"; then
            SERVER_PORT=$port
            break
        fi
    done
fi
[ -n "${SERVER_PORT:-}" ] || fail "Ports 8080 to 8089 are all in use. Set SERVER_PORT to a free port, then try again."
export SERVER_PORT

if [ ! -d frontend/node_modules ]; then
    echo "Installing the frontend packages..."
    (cd frontend && npm ci)
fi

# A copy of the live database in the project folder is used when there is one.
# The path is relative to the backend folder.
if [ -z "${DB_PATH:-}" ] && [ -f watchtower-live.db ]; then
    export DB_PATH=../watchtower-live.db
fi
[ -z "${DB_PATH:-}" ] || echo "Database: $DB_PATH"

echo "Starting the backend on port $SERVER_PORT. The first start can take a few minutes..."
(cd backend && exec sh ./gradlew bootRun) &
backend_pid=$!
# This ends the Gradle client, and Gradle then stops the backend. It has to be -9:
# in Git Bash on Windows, Java ignores a normal kill.
trap 'kill -9 "$backend_pid" 2>/dev/null || true' EXIT

until curl -sf -o /dev/null "http://localhost:$SERVER_PORT/actuator/health"; do
    kill -0 "$backend_pid" 2>/dev/null || fail "The backend did not start. Read the error above."
    sleep 2
done

echo "Opening http://localhost:5173 - press Ctrl+C to stop Watchtower."
cd frontend
npm run dev -- --open
