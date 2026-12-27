# `lib/`

| File | What it does |
|---|---|
| `liveStream.ts` | The shared live connection for status and health updates |
| `appState.ts` | Works out which state and badge to show for an application |
| `appRoute.ts` | Addresses of application pages |
| `userPermissions.ts` | Mirrors server rules to hide actions that would be refused |
| `duration.ts` | Time since a given moment |
| `uiText.ts` | Default text and icon names, and which database overrides are usable |
| `uiTextContext.tsx` | Loads the database overrides: the public ones before sign-in or during a forced password change, and all of them after that; components get text from `useUiText` (uses React) |
| `scroll.ts` | Detects whether a list is scrolled to the bottom |
| `theme.tsx` | Light and dark theme (uses React) |
