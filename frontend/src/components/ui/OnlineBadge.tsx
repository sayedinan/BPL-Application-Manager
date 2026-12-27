import { Badge } from '@/components/ui/Badge';
import { useUiText } from '@/lib/uiTextContext';

/** "Online" or "Offline", for an application or a user. */
export function OnlineBadge({ online }: { online?: boolean }): JSX.Element {
  const text = useUiText();
  return <Badge tone={online ? 'online' : 'offline'}>{text(online ? 'status.online' : 'status.offline')}</Badge>;
}
