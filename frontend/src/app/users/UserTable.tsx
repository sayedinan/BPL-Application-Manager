import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { OnlineBadge } from '@/components/ui/OnlineBadge';
import type { Role } from '@/auth/AuthContext';
import { useUiText } from '@/lib/uiTextContext';
import { canManageUser } from '@/lib/userPermissions';
import { roleLabel, roleTone, type User } from './types';

interface UserTableProps {
  users: User[];
  /** The signed-in account. */
  viewer: { id: string; role: Role } | null;
  appNameById: Map<number, string>;
  /** The account being deleted right now, if any. */
  deletingId: string | null;
  onView: (user: User) => void;
  onEdit: (user: User) => void;
  onDelete: (user: User) => void;
}

export function UserTable({
  users,
  viewer,
  appNameById,
  deletingId,
  onView,
  onEdit,
  onDelete,
}: UserTableProps): JSX.Element {
  const text = useUiText();

  return (
    <Card className="overflow-x-auto">
      <table className="w-full text-sm sm:min-w-[38rem]">
        <thead>
          <tr className="border-b border-rule bg-sunken text-left text-xs font-semibold uppercase tracking-wider text-muted">
            <th className="hidden px-3 py-3 font-semibold w-12 sm:table-cell">#</th>
            <th className="px-2 py-3 font-semibold sm:px-4">{text('userList.column.username')}</th>
            <th className="hidden px-4 py-3 font-semibold sm:table-cell">{text('userList.column.applications')}</th>
            <th className="px-2 py-3 font-semibold sm:px-4">{text('userList.column.role')}</th>
            <th className="hidden px-4 py-3 font-semibold sm:table-cell">{text('userList.column.status')}</th>
            <th className="px-2 py-3 font-semibold text-right sm:px-4">{text('userList.column.actions')}</th>
          </tr>
        </thead>
        <tbody className="bg-panel">
          {users.map((u, index) => {
            const rowNum = index + 1;
            const isSelf = viewer?.id === u.id;
            const canManageRow = canManageUser(viewer?.role, u.role);
            return (
              <tr key={u.id} className="border-b border-rule transition-theme last:border-0 hover:bg-sunken">
                <td className="hidden px-3 py-3 text-xs text-muted sm:table-cell">{rowNum}</td>
                <td className="break-all px-2 py-3 font-medium text-ink sm:break-normal sm:px-4">
                  {u.username}
                  {isSelf && <span className="ml-2 text-xs font-normal text-muted">{text('userList.you')}</span>}
                </td>
                <td className="hidden px-4 py-3 sm:table-cell">
                  {u.role !== 'USER' ? (
                    <span className="text-xs text-muted">{text('userList.applications.all')}</span>
                  ) : (u.assignedApplicationIds ?? []).length === 0 ? (
                    <span className="text-xs italic text-muted">{text('userList.applications.none')}</span>
                  ) : (
                    <div className="flex flex-wrap gap-1">
                      {u.assignedApplicationIds.map((appId) => (
                        <Badge key={appId} tone="neutral" dot={false}>
                          {appNameById.get(appId) ?? `#${appId}`}
                        </Badge>
                      ))}
                    </div>
                  )}
                </td>
                <td className="px-2 py-3 sm:px-4">
                  <Badge tone={roleTone(u.role)} dot={false}>
                    {roleLabel(u.role)}
                  </Badge>
                </td>
                <td className="hidden px-4 py-3 sm:table-cell">
                  {u.must_change_password ? (
                    <Badge tone="pending">Must change password</Badge>
                  ) : (
                    <OnlineBadge online={u.online} />
                  )}
                </td>
                <td className="px-2 py-3 sm:px-4">
                  <div className="flex flex-col items-end gap-2 sm:flex-row sm:justify-end">
                    <Button
                      size="sm"
                      variant="secondary"
                      onClick={() => onView(u)}
                      title={text('userList.button.view')}
                      aria-label={text('userList.button.view')}
                    >
                      <svg
                        width="16"
                        height="16"
                        viewBox="0 0 24 24"
                        fill="none"
                        stroke="currentColor"
                        strokeWidth="2"
                        strokeLinecap="round"
                        strokeLinejoin="round"
                        aria-hidden="true"
                      >
                        <path d="M1 12s4-7 11-7 11 7 11 7-4 7-11 7S1 12 1 12z" />
                        <circle cx="12" cy="12" r="3" />
                      </svg>
                    </Button>
                    {canManageRow && (
                      <>
                        <Button
                          size="sm"
                          variant="secondary"
                          onClick={() => onEdit(u)}
                          aria-label={text('userList.button.edit.label', { name: u.username })}
                          title={isSelf ? 'Can edit assignments only (cannot delete self)' : undefined}
                        >
                          {text('userList.button.edit')}
                        </Button>
                        <Button
                          size="sm"
                          variant="dangerOutline"
                          loading={deletingId === u.id}
                          disabled={isSelf}
                          onClick={() => onDelete(u)}
                          aria-label={text('userList.button.delete.label', { name: u.username })}
                          title={isSelf ? 'Cannot delete your own account' : undefined}
                        >
                          {text('userList.button.delete')}
                        </Button>
                      </>
                    )}
                  </div>
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </Card>
  );
}
