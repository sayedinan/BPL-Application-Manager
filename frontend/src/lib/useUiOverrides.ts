import { useEffect, useState } from 'react';

import { api } from '@/api/client';
import { API } from '@/api/endpoints';
import { toOverrides, type UiOverrides } from '@/lib/uiText';

/** Loads the overrides once, when the component appears. None until then, or when loading fails. */
export function useUiOverrides(): UiOverrides {
  const [overrides, setOverrides] = useState<UiOverrides>({});

  useEffect(() => {
    api
      .get<unknown>(API.UI_OVERRIDES)
      .then((answer) => setOverrides(toOverrides(answer)))
      .catch(() => setOverrides({})); // the defaults still show
  }, []);

  return overrides;
}
