# `app/`

Layout, routes and most pages.

| File | What it does |
|---|---|
| `App.tsx` | Providers, route table, role guards, access-denied page |
| `Shell.tsx` | Navigation and page frame |
| `RequireAuth.tsx` | Requires sign-in and enforces the forced password change |
| `AuthHydrator.tsx` | Loads the signed-in user when the page opens |
| `PresenceConnection.tsx` | Starts and stops the live connection with sign-in and sign-out |
| `Dashboard.tsx`, `dashboard/`, `ApplicationRow.tsx`, `SummaryTiles.tsx` | Application list, start and stop, summary numbers; loading, live updates and sorting are in `dashboard/` |
| `ApplicationDetailsPage.tsx`, `applicationDetails/` | The page for one application, and its loading and sections |
| `ApplicationsPage.tsx`, `applications/`, `ApplicationGroupModal.tsx` | Management of applications and groups; the form, its connection test and the table are in `applications/` |
| `UsersPage.tsx`, `users/` | User management; the table and the dialogs are in `users/` |
| `LogsPage.tsx`, `logs/`, `AuditList.tsx`, `auditFormat.ts` | The audit log page; `logs/AuditLogBox.tsx` holds the box, and loading, the live connection and the filters are in `logs/` |
