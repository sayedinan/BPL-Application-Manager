# `auth/`

| File | What it does |
|---|---|
| `AuthContext.tsx` | Holds the signed-in user and sign-in status |
| `LoginPage.tsx` | Sign-in form |
| `ChangePasswordPage.tsx` | Password change |
| `AuthLayout.tsx` | Layout of the signed-out and forced-password screens |

The sign-in route guard is `../app/RequireAuth.tsx`; role guards are in
`../app/App.tsx`. These guards only shape the screen. The server enforces access.
