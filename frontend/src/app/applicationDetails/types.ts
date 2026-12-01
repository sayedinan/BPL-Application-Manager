// What one application’s page receives from the server.

export interface ApplicationSummary {
  id: number;
  name: string;
  online: boolean;
  startedAt: string | null;
}

export interface AppStats {
  createdAt: string;
  totalUptimeSeconds: number;
  totalDowntimeSeconds: number;
  currentlyOnline: boolean;
  currentStreakStartedAt: string | null;
  lastRanAt: string | null;
  lastWentOnlineAt: string | null;
  lastWentOfflineAt: string | null;
  recentTransitions: { online: boolean; at: string }[];
}
