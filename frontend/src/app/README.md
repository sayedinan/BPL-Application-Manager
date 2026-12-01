# `app/`

Layout, routes and most pages.

| File | What it does |
|---|---|
| `App.tsx` | Providers, route table, role guards, access-denied page |
| `Shell.tsx` | Navigation and page frame |
| `RequireAuth.tsx` | Requires sign-in and enforces the forced password change |
| `AuthHydrator.tsx` | Loads the signed-in user when the page opens |
| `PresenceConnection.tsx` | Starts and stops the live connection with sign-in and sign-out |
| `Dashboard.tsx`, `ApplicationRow.tsx`, `SummaryTiles.tsx` | Application list, start and stop, summary numbers |
| `ApplicationDetailsPage.tsx` | The page for one application |
| `ApplicationsPage.tsx`, `ApplicationGroupModal.tsx` | Management of applications and groups |
| `UsersPage.tsx` | User management |
| `LogsPage.tsx`, `LogsBox.tsx`, `AuditList.tsx`, `auditFormat.ts` | Audit and application logs |
