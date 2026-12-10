# `api/`

- `client.ts`: the shared request function (`apiFetch`, `api`). It sends the
  session cookie and the `X-WATCHTOWER-CSRF` header, turns error responses into
  `ApiError` (with a `code`), and reloads to `/login` on a `401` unless the call
  sets `skipAuthRedirect`.
- `endpoints.ts`: endpoint paths.
- `client.test.ts`: tests for the client.

The live (WebSocket) connection is not here; see `../lib/liveStream.ts` and
`../app/logs/useLogFeed.ts`.
