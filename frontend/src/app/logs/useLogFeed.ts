import { useEffect, useRef, useState } from 'react';
import { Client, ReconnectionTimeMode } from '@stomp/stompjs';
import { api, ApiError } from '@/api/client';
import { API } from '@/api/endpoints';
import { AUDIT_PAGE_SIZE, MAX_LOG_LINES, type AuditLogRow, type LogLineRow, type LogSource } from './types';

const latestLines = (lines: string[]) => lines.slice(-MAX_LOG_LINES);

/**
 * What the viewer shows for one selection: the stored history, loaded once, then every new message of
 * the topic, over a WebSocket of its own. Choosing something else closes the old connection first.
 *
 * @param connectionNonce raise it to start over with a fresh connection ("Reconnect now")
 * @param onSelectionChange called when a new selection starts loading
 */
export function useLogFeed(
  source: LogSource,
  selectedAppId: number | null,
  connectionNonce: number,
  onSelectionChange: () => void,
) {
  // Application source: raw lines. Audit source: structured rows, rendered as a list.
  const [lines, setLines] = useState<string[]>([]);
  const [auditRows, setAuditRows] = useState<AuditLogRow[]>([]);
  const [auditTotal, setAuditTotal] = useState(0);
  const [historyError, setHistoryError] = useState<string | null>(null);
  // True from the moment a selection is made until its history arrives, so an empty
  // list reads as "loading", not "nothing here".
  const [historyLoading, setHistoryLoading] = useState(true);
  // Failed connection attempts since the last successful one.
  const [reconnectAttempt, setReconnectAttempt] = useState(0);
  const onSelectionChangeRef = useRef(onSelectionChange);
  onSelectionChangeRef.current = onSelectionChange;

  // What came in live while the history was still loading, so that the history does not wipe it out.
  const liveWhileLoading = useRef<{ lines: { number: number | null; content: string }[]; rows: AuditLogRow[] }>({
    lines: [],
    rows: [],
  });
  const historyPending = useRef(false);
  const loadedSelection = useRef('');

  // History is fetched once per selection (never per incoming message), and again on "Reconnect now",
  // to fill in what was missed while the connection was down.
  useEffect(() => {
    if (source === 'application' && selectedAppId === null) return;
    let cancelled = false;
    const selection = `${source}:${selectedAppId}`;
    const sameSelection = loadedSelection.current === selection;
    loadedSelection.current = selection;
    liveWhileLoading.current = { lines: [], rows: [] };
    historyPending.current = true;
    if (!sameSelection) {
      setLines([]);
      setAuditRows([]);
      setAuditTotal(0);
      setHistoryError(null);
      setHistoryLoading(true);
      onSelectionChangeRef.current();
    }

    async function loadHistory() {
      try {
        if (source === 'application') {
          const rows = await api.get<LogLineRow[]>(API.APPLICATIONS.LOGS(selectedAppId as number));
          if (!cancelled) {
            setHistoryError(null);
            const newest = Math.max(0, ...rows.map((r) => r.line_number));
            const liveLater = liveWhileLoading.current.lines.filter((l) => l.number === null || l.number > newest);
            setLines(latestLines([...rows.map((r) => r.content), ...liveLater.map((l) => l.content)]));
          }
        } else {
          const res = await api.get<{ items: AuditLogRow[]; total?: number }>(
            `${API.AUDIT_LOGS}?page=0&size=${AUDIT_PAGE_SIZE}`,
          );
          if (!cancelled) {
            setHistoryError(null);
            // Server returns newest first; the viewer reads oldest to newest and follows the bottom.
            const stored = res.items.slice().reverse();
            const liveLater = liveWhileLoading.current.rows.filter(
              (row) => row.id == null || !stored.some((s) => s.id === row.id),
            );
            setAuditRows([...stored, ...liveLater].slice(-AUDIT_PAGE_SIZE));
            setAuditTotal((res.total ?? res.items.length) + liveLater.length);
          }
        }
      } catch (err) {
        if (!cancelled) {
          setHistoryError(err instanceof ApiError ? err.message : 'Failed to load log history.');
        }
      } finally {
        if (!cancelled) {
          historyPending.current = false;
          liveWhileLoading.current = { lines: [], rows: [] };
          setHistoryLoading(false);
        }
      }
    }

    void loadHistory();
    return () => {
      cancelled = true;
    };
  }, [source, selectedAppId, connectionNonce]);

  // One topic at a time: the cleanup deactivates the old client before the next
  // effect run subscribes to the new topic.
  useEffect(() => {
    if (source === 'application' && selectedAppId === null) return;
    const wsProtocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
    const brokerURL = `${wsProtocol}//${window.location.host}/ws`;
    // SPEC §5.3: 1, 2, 4, 8, 16, then every 30 seconds.
    const client = new Client({
      brokerURL,
      debug: () => {},
      reconnectDelay: 1000,
      maxReconnectDelay: 30000,
      reconnectTimeMode: ReconnectionTimeMode.EXPONENTIAL,
    });
    let disposed = false;
    setReconnectAttempt(0);
    client.onWebSocketClose = () => {
      if (!disposed) setReconnectAttempt((a) => a + 1);
    };
    const topic = source === 'application' ? `/topic/application-logs/${selectedAppId}` : '/topic/audit-log';

    client.onConnect = () => {
      setReconnectAttempt(0);
      client.subscribe(topic, (msg) => {
        if (source === 'application') {
          let content = msg.body;
          let number: number | null = null;
          try {
            const message = JSON.parse(msg.body);
            content = message.content;
            number = typeof message.lineNumber === 'number' ? message.lineNumber : null;
          } catch {
            // Not JSON: the text itself is the line.
          }
          if (historyPending.current) liveWhileLoading.current.lines.push({ number, content });
          setLines((prev) => latestLines([...prev, content]));
          return;
        }
        try {
          const row = JSON.parse(msg.body) as AuditLogRow;
          if (historyPending.current) liveWhileLoading.current.rows.push(row);
          // A row can arrive both in the history fetch and live; keep one copy.
          setAuditRows((prev) =>
            row.id != null && prev.some((r) => r.id === row.id) ? prev : [...prev, row].slice(-AUDIT_PAGE_SIZE),
          );
          setAuditTotal((n) => n + 1);
        } catch {
          // Ignore a malformed audit message rather than showing a broken row.
        }
      });
    };

    client.activate();
    return () => {
      disposed = true;
      void client.deactivate();
    };
  }, [source, selectedAppId, connectionNonce]);

  return { lines, auditRows, auditTotal, historyError, historyLoading, reconnectAttempt };
}
