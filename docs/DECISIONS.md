# Decisions

## 2026-12-09 Password reset: own rate limiter and async handling

- Decision: password reset uses its own per-address limiter (5/min, `rate-limit.password-reset-per-minute`) instead of the login limiter, so reset spam cannot block sign-in. Forgot-password requests are handled asynchronously on a small bounded executor (`passwordResetExecutor`), which removes a timing oracle between known and unknown accounts.
- Model: Claude Opus 5.5 (orchestrator) / Sonnet workers.

## 2026-12-27 Interface text: defaults in code, overrides in the database

- Decision: the maintenance dialog's text and title icon, the menu, page titles, summary tiles and status names with their icons, and the Dashboard page's text (labels, empty-state texts, hourly-bar help, group and row texts, toasts), the application page's text, the Applications page, the application form, the group dialog and the health settings dialog, the hourly-bar tooltips, the Users page and its dialogs, the Audit log page, the live log status, the user menu, the theme, dialog close and show-password buttons, and the sign-in, forgot-password, reset-password and change-password pages can be overridden in the `ui_override` table, with SQL only. Defaults stay in the code, so a missing or invalid row, or a failed request, never breaks a page. Before sign-in, a public part (the texts of the sign-in and password pages) is loaded; after sign-in, the full set is loaded once, so a change shows after a page refresh. The whole stop dialog stays in code, because its title and button name the action being confirmed and must stay true together with its message. Error messages, limits, permissions and button actions stay in code too.
- Reason: wording changes should not need a redeploy. Failure messages and server content stay in code. An admin screen was left out until someone other than the developers needs to edit the text; the table, keys and read API would stay the same. Confirmations, security steps, test results and rule hints stay in code, because they must stay true together with what the code does. Role names stay in code because the role list grants access and the permission hints use the same names. Audit action names and results stay because search and filters work on them.
- Model: Claude Opus 5.6.

## 2026-12-27 Interface text before sign-in: public read with a fixed list

- Decision: `GET /api/v1/public/ui-overrides` returns the overrides for a fixed list of 35 keys: the texts of the sign-in, forgot-password, reset-password and change-password pages, and `theme.toLight`, `theme.toDark`, `passwordField.show` and `passwordField.hide`. The list is written in the code, the request takes no input, the query only returns keys from that list, and the path is also allowed during a forced password change. `GET /api/v1/ui-overrides` still needs a sign-in.
- Reason: these pages have no session, so they need a read without one. A fixed list means a new key cannot leak by accident.
- Consequence: these texts are public. Anyone can read them without an account, so nothing private may be written in them.
- Undo: remove the endpoint and its two access rules (`SecurityConfig` and `PasswordChangeRequiredFilter`); the pages then show the defaults.
- Model: Claude Opus 5.6 (plan) / Sonnet workers.

## 2026-12-27 HTTPS certificate outside the repository, no localhost exception in Caddy

- Decision: Compose mounts the certificate folder from `CADDY_CERTS_DIR` (default `./caddy_certs`). Caddy opens the site only on `CORS_ORIGIN`; `localhost` and `127.0.0.1` are no longer exempt.
- Reason: the key in Git is public, and a key outside the repository cannot be committed. A remote client can send any Host header, so an exemption by name let a forged Host past the address check.
- Consequence: checks on the server send the Host header (README, Checks on the server). Anything that calls `https://localhost:8443` without it is disconnected. The new certificate takes effect only after `CADDY_CERTS_DIR` is set and Caddy is recreated.
- Undo: certificate: remove `CADDY_CERTS_DIR` from `.env` and recreate Caddy. Address check: revert the `Caddyfile` change, pull, and recreate Caddy with `--force-recreate`.
- Model: Claude Opus 5.6 (plan) / Sonnet workers.

## 2026-12-27 Every interface text is a row in the database

- Decision: migration V9 adds all interface texts and icons to `ui_override` with their current values. Existing rows are kept.
- Reason: people edit the names directly in the table, on the PC and on the server, and an empty table does not show what can be changed.
- Consequence: the row wins over the default in the code. Changing a default in the code no longer changes what users see, and a new text needs a row in a new migration (`DefaultUiTextRowsTest` fails without it).
- Undo: `DELETE FROM ui_override;` shows the defaults from the code again, and also removes edited texts. Never edit or remove V9 after it has run.
- Model: Claude Opus 5.6.

## 2026-12-27 Spring Boot 4.2 instead of 3.5

- Decision: the backend moves from Spring Boot 3.5.16 to 4.2.1, and the code from Jackson 2 to Jackson 3. `spring.jackson.use-jackson2-defaults: true` keeps the JSON rules of the old version. The separate version pins for Tomcat, Jackson and Log4j are removed, because Spring Boot now brings later versions.
- Reason: free security fixes for 3.5 ended on 2026-06-30. 4.0 ends on 2026-12-31 and 4.1 on 2027-07-31; 4.2 is supported until 2027-12-31.
- Consequence: SSH passwords and sign-in sessions stored by the old version can be read by the new one (checked with Spring Security 6.5.11 and 7.2.1). `Encryptors.delux`, which encrypts the SSH passwords, is now deprecated; replacing it later needs a plan for the stored passwords.
- Undo: revert the change and redeploy. There is no database migration in it.
- Model: Claude Opus 5.6.
