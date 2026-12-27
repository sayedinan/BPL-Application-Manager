import { Badge } from '@/components/ui/Badge';
import { useUiText } from '@/lib/uiTextContext';
import { describeHealth } from './healthState';
import type { HealthLatest } from './types';

export function HealthBadge({ health }: { health: HealthLatest }): JSX.Element {
  const { tone, label } = describeHealth(health, useUiText());
  return <Badge tone={tone}>{label}</Badge>;
}
