import { Badge } from '@/components/ui/Badge';
import { describeHealth } from './healthState';
import type { HealthLatest } from './types';

export function HealthBadge({ health }: { health: HealthLatest }): JSX.Element {
  const { tone, label } = describeHealth(health);
  return <Badge tone={tone}>{label}</Badge>;
}
