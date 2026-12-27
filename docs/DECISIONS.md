# Decisions

## 2026-12-09 Password reset: own rate limiter and async handling

- Decision: password reset uses its own per-address limiter (5/min, `rate-limit.password-reset-per-minute`) instead of the login limiter, so reset spam cannot block sign-in. Forgot-password requests are handled asynchronously on a small bounded executor (`passwordResetExecutor`), which removes a timing oracle between known and unknown accounts.
- Model: Claude Opus 5.5 (orchestrator) / Sonnet workers.

## 2026-12-27 Interface text: defaults in code, overrides in the database

- Decision: the maintenance dialog's text and title icon can be overridden in the `ui_override` table, with SQL only. Defaults stay in the code, so a missing or invalid row, or a failed request, never breaks the dialog. Error messages, limits, permissions and button actions stay in code.
- Reason: wording changes should not need a redeploy. An admin screen was left out until someone other than the developers needs to edit the text; the table, keys and read API would stay the same.
- Model: Claude Opus 5.6.
