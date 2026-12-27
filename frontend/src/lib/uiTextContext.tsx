// A context, its provider and its hook in one file, as in AuthContext.
/* eslint-disable react-refresh/only-export-components */
import { createContext, useContext, useEffect, useState, type ReactNode } from 'react';

import { api } from '@/api/client';
import { API } from '@/api/endpoints';
import { useAuth } from '@/auth/AuthContext';
import { toOverrides, uiText, type UiOverrides, type UiText } from '@/lib/uiText';

/** The database overrides. None outside the provider, so the defaults show. */
export const UiTextContext = createContext<UiOverrides>({});

/**
 * Loads the public overrides before sign-in or during a forced password change, and all of them after that.
 * Until then, or when loading fails, the defaults show.
 */
export function UiTextProvider({ children }: { children: ReactNode }): JSX.Element {
  const { status, user } = useAuth();
  // The server refuses the full set until a forced password change is done.
  const source =
    status === 'unknown'
      ? null
      : status === 'authenticated' && user?.mustChangePassword === false
        ? API.UI_OVERRIDES
        : API.PUBLIC_UI_OVERRIDES;
  const [overrides, setOverrides] = useState<UiOverrides>({});

  useEffect(() => {
    if (!source) return;
    let current = true; // a late answer must not replace a newer one
    const request =
      source === API.PUBLIC_UI_OVERRIDES
        ? api.get<unknown>(source, { skipAuthRedirect: true })
        : api.get<unknown>(source);
    request
      .then((answer) => {
        if (current) setOverrides(toOverrides(answer));
      })
      .catch(() => {}); // what is already shown stays
    return () => {
      current = false;
    };
  }, [source]);

  return <UiTextContext.Provider value={overrides}>{children}</UiTextContext.Provider>;
}

/** Gives the text for a key: the database override, or the default. */
export function useUiText(): UiText {
  const overrides = useContext(UiTextContext);
  return (key, values) => uiText(overrides, key, values);
}
