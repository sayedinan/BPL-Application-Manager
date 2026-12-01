# Formatter settings

**Chosen by the owner on 2026-12-01: frontend A, backend A. Both are applied.**
The text below is the proposal as it was written before that choice.

Tried 2026-12-01 on throwaway clones. Nothing on the branch had been formatted.

A formatter rewrites layout automatically, so nobody has to argue about it. The
first run changes many lines. That run gets its own commit, listed in
`.git-blame-ignore-revs` so that `git blame` can skip it. Other branches that
touch the same files will have conflicts.

## Frontend: Prettier 3.10.1

Both use single quotes and trailing commas.

| Option | Changed under `frontend/src` | Lines added / removed | Checks |
|---|---|---|---|
| **A. 120 characters (recommended)** | 42 files | +1109 / -734 | 102 tests, lint, type check, build passed |
| B. 100 characters | 53 files | +1680 / -734 | 102 tests, lint, type check, build passed |

**Why A:** a smaller change. Existing code often has lines longer than 100.
**Cost:** longer lines are harder to read side by side.

Example with B (the narrower one), showing the kind of change:

```diff
-      const path = action === 'start' ? API.APPLICATIONS.START(app.id) : API.APPLICATIONS.STOP(app.id);
+      const path =
+        action === 'start' ? API.APPLICATIONS.START(app.id) : API.APPLICATIONS.STOP(app.id);
```

## Backend: Spotless 8.12.0

| Option | Changed under `backend/src` | Lines added / removed | Tests |
|---|---|---|---|
| **A. Palantir Java Format 2.103.0 (recommended)** | 144 files | +3512 / -2295 | 278 passed |
| B. Google Java Format 1.28.0, AOSP style | 173 files | +6043 / -4037 | 278 passed |
| C. Light: remove unused imports, trailing spaces, add final newline | about 28 files | +16 / -31 (includes the build file) | 278 passed |

All three also leave existing dependency versions in `gradle.lockfile` in place.
A and B also sort imports.

**Why A:** four-space indentation like the current code, longer lines than B, and
a much smaller change than B.
**B:** widely known, but changes the most here. Version 1.28.0 is the newest that
runs when Gradle runs on Java 17, as it did on the test computer.
**C:** smallest, but does not make layout consistent.

Example with A:

```diff
-    private ResponseEntity<Map<String, Object>> doStart(Long id, String idempotencyKey, HttpServletRequest httpRequest) {
+    private ResponseEntity<Map<String, Object>> doStart(
+            Long id, String idempotencyKey, HttpServletRequest httpRequest) {
```

## Not checked yet

The text inside strings (email and SMS messages, scripts) was not compared line
by line in these trials. Tests passed. That comparison is part of applying the
chosen formatter.

## Reply with

For example: **"frontend A, backend A"**.
