# How the main screens behave before the refactor

Checked 2026-12-01 in Chromium with `playwright-cli`, on an empty temporary
database, dev profile, mail and SMS unset. Stages 3 and 4 repeat this list.
Screenshots are in `screenshots/`; all accounts and contacts in them are fake.

Port 8080 was in use on the test machine, so the backend ran with
`SERVER_PORT=18080` and a temporary, uncommitted copy of `vite.config.ts` whose
proxy pointed there.

| Screen | Steps | Seen |
|---|---|---|
| Login | open `/` | Redirects to `/login` (01) |
| Login | wrong password | "Incorrect username or password." (02) |
| Forced password change | first sign-in, then open `/users` | Stays on `/change-password` (03) |
| Password rules | too short; mismatch; contains username | Each is rejected with a message (04) |
| Dashboard, Sys.Admin | no applications | "No applications yet" with "Add application" (05); dark mode works (16) |
| Logs | open `/logs` | Audit log with filters, marked "Live"; failed and successful logins and the password change are listed (06) |
| Applications | open, then "+ Add Application" | Empty list (07). "Test Connection" and "Create Application" are disabled on an empty form (10) |
| Users | list, "+ Add User", empty submit | Required-field messages (08, 09) |
| Users | duplicate username | "This username is already taken." |
| Users | create a User, create an Admin | Temporary password shown once. Admins are created through `POST /api/v1/users/create-admin`, others through `POST /api/v1/users` |
| Users | details, edit, delete | Dialogs open (13, 14, 15). Delete asks for confirmation; it was not confirmed. Edit was not saved |
| User menu | open, sign out | "Change password" and "Sign out" (17). After sign-out, `/users` redirects to `/login` |
| Unknown application | `/apps/missing` | "Application not found" |
| Unknown route | `/nope` (Admin, User) | Redirects to the dashboard |

## What each role sees

| Role | Navigation | `/logs` | `/applications` | `/users` |
|---|---|---|---|---|
| Sys.Admin | Dashboard, Logs, Applications, Users | allowed | allowed | allowed |
| Admin | Dashboard, Logs, Users (11) | allowed | access denied page | allowed |
| User | Dashboard (12) | access denied page | access denied page | access denied page |

## Console and network

The only failed request recorded by the page listeners was
`401 GET /api/v1/auth/me` before sign-in, which also appears as a console error.
The listeners covered the Admin, User and final Sys.Admin passes; the earlier
steps were not all captured. Rejected input (wrong password, duplicate
username) is expected to return error responses.

## Not verified

These need a real or fake target server: creating, editing and deleting an
application; Test Connection; start and stop; application logs; health panels,
health settings, maintenance windows; application groups with applications;
assigning applications to users; live status updates; email and SMS delivery.

Resetting a user's password, confirming a delete, saving a user edit, the
voluntary password change and small screen sizes were also not checked.

## After the refactor (2026-12-02)

The same list was repeated on the final code in Chromium with `playwright-cli`, on a
new empty temporary database (dev profile, backend on port 18080, the page on 5173
through a temporary Vite config that was deleted afterwards; mail and SMS unset).
Everything in the first table behaved as before: sign-in redirect, wrong password,
forced password change (too short, mismatch, contains the username), empty
Dashboard, audit log marked "Live", empty Applications list with "Test Connection"
and "Create Application" disabled, required-field messages, duplicate username,
creating a User and an Admin with the temporary password shown once, the details,
edit and delete dialogs (delete and save were not confirmed), the user menu,
sign-out, `/apps/missing` and `/nope`.

Also checked this time:

- **Live connection:** after 35 seconds on the Dashboard there was no "disconnected"
  warning; the log page said "Live"; a password reset made through the API appeared
  in the open audit log at once.
- **Roles:** an Admin sees Dashboard, Logs and Users, is allowed on `/logs` and
  `/users`, and gets the access-denied page on `/applications`. A User sees only the
  Dashboard and gets the access-denied page on the other three. Both had to change
  the temporary password first.
- **Dark mode:** the `dark` class is set and the Dashboard is readable.
- **Narrow screen (390 px wide):** Dashboard, Users and Logs fit without sideways
  scrolling.
- **Console and network:** the only failed request was `401 GET /api/v1/auth/me`
  before sign-in. Deliberately rejected input gave the expected 400, 401 and 409.

A first attempt used port 5174, whose origin the backend's live-connection check (dev setting
`allowed-origins: http://localhost:5173`) refuses, so the live connection failed with
403 there. That was the test setup, not the app.

Still **not verified**, as before: anything that needs a target server (creating,
editing and deleting an application, Test Connection, start and stop, application
logs, health panels and settings, maintenance windows, groups with applications,
assigning applications to users, live status of an application), email and SMS
delivery, and a signed-in check of the screens on staging by another person.
