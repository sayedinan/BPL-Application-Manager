import { useEffect, useRef, useState } from 'react';
import { onLiveStreamState } from '@/lib/liveStream';

/** Whether the tab's live connection is up. The ref is for timers, which must not restart when it changes. */
export function useLiveConnection() {
  const [connected, setConnected] = useState(false);
  const connectedRef = useRef(false);

  useEffect(
    () =>
      onLiveStreamState((up) => {
        connectedRef.current = up;
        setConnected(up);
      }),
    [],
  );

  return { connected, connectedRef };
}

const WARN_AFTER_MS = 30000;

/** True once the live connection has been down for 30 seconds. Short drops are normal. */
export function useLongDisconnect(connected: boolean): boolean {
  const [longDisconnect, setLongDisconnect] = useState(false);
  useEffect(() => {
    if (connected) {
      setLongDisconnect(false);
      return;
    }
    const timer = setTimeout(() => setLongDisconnect(true), WARN_AFTER_MS);
    return () => clearTimeout(timer);
  }, [connected]);
  return longDisconnect;
}
