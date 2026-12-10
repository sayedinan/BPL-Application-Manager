# Decisions

## 2026-12-09 Password reset: own rate limiter and async handling

- Decision: password reset uses its own per-address limiter (5/min, `rate-limit.password-reset-per-minute`) instead of the login limiter, so reset spam cannot block sign-in. Forgot-password requests are handled asynchronously on a small bounded executor (`passwordResetExecutor`), which removes a timing oracle between known and unknown accounts.
- Model: Claude Opus 5.5 (orchestrator) / Sonnet workers.
