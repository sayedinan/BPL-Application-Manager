import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import type { ApplicationSummary } from './types';

type Choose = (app: ApplicationSummary) => void;

interface ApplicationTableProps {
  apps: ApplicationSummary[];
  /** The application being deleted right now, if any. */
  deletingId: number | null;
  onHealth: Choose;
  onGroup: Choose;
  onEdit: Choose;
  onDelete: Choose;
}

export function ApplicationTable({ apps, deletingId, onHealth, onGroup, onEdit, onDelete }: ApplicationTableProps) {
  return (
    <Card className="overflow-x-auto">
      <table className="w-full text-sm">
        <thead>
          <tr className="border-b border-rule bg-sunken text-left text-xs font-semibold uppercase tracking-wider text-muted">
            <th className="px-3 py-3 font-semibold sm:px-4">Name</th>
            <th className="hidden px-4 py-3 font-semibold sm:table-cell">Status</th>
            <th className="px-3 py-3 font-semibold text-right sm:px-4">Actions</th>
          </tr>
        </thead>
        <tbody className="bg-panel">
          {apps.map((app) => (
            <tr key={app.id} className="border-b border-rule transition-theme last:border-0 hover:bg-sunken">
              <td className="px-3 py-3 [overflow-wrap:anywhere] sm:[overflow-wrap:normal] font-medium text-ink sm:px-4">
                {app.name}
                {/* Phones have no room for a Status column. */}
                <div className="mt-1 sm:hidden">
                  <Badge tone={app.online ? 'online' : 'offline'}>{app.online ? 'Online' : 'Offline'}</Badge>
                </div>
              </td>
              <td className="hidden px-4 py-3 sm:table-cell">
                <Badge tone={app.online ? 'online' : 'offline'}>{app.online ? 'Online' : 'Offline'}</Badge>
              </td>
              <td className="px-3 py-3 sm:px-4">
                <div className="ml-auto grid w-36 grid-cols-2 gap-2 sm:flex sm:w-auto sm:justify-end">
                  <Button
                    size="sm"
                    variant="secondary"
                    onClick={() => onHealth(app)}
                    aria-label={`Health settings for ${app.name}`}
                  >
                    Health
                  </Button>
                  <Button
                    size="sm"
                    variant="secondary"
                    onClick={() => onGroup(app)}
                    title={app.groupName ?? 'No group'}
                    aria-label={`Group for ${app.name}`}
                  >
                    Group
                  </Button>
                  <Button
                    size="sm"
                    variant="secondary"
                    disabled={app.online}
                    onClick={() => onEdit(app)}
                    aria-label={`Edit ${app.name}`}
                    title={app.online ? 'Must be Offline to edit' : undefined}
                  >
                    Edit
                  </Button>
                  <Button
                    size="sm"
                    variant="dangerOutline"
                    disabled={app.online || deletingId === app.id}
                    onClick={() => onDelete(app)}
                    aria-label={`Delete ${app.name}`}
                    title={app.online ? 'Must be Offline to delete' : undefined}
                  >
                    {deletingId === app.id ? 'Deleting…' : 'Delete'}
                  </Button>
                </div>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </Card>
  );
}
