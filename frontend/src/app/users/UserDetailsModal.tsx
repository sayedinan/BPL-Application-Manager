import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Modal } from '@/components/ui/Modal';
import { useUiText } from '@/lib/uiTextContext';
import { OnlineBadge } from '@/components/ui/OnlineBadge';
import { roleLabel, roleTone, type User } from './types';

function DetailRow({ label, children }: { label: string; children: React.ReactNode }): JSX.Element {
  return (
    <div className="flex items-start justify-between gap-4 py-2.5 first:pt-0 last:pb-0">
      <dt className="shrink-0 text-muted">{label}</dt>
      <dd className="min-w-0 break-words text-right font-medium text-ink">{children}</dd>
    </div>
  );
}

interface UserDetailsModalProps {
  user: User;
  /** Application names by ID. An unknown ID is shown as `#id`. */
  appNameById: Map<number, string>;
  onClose: () => void;
}

export function UserDetailsModal({ user, appNameById, onClose }: UserDetailsModalProps): JSX.Element {
  const text = useUiText();

  return (
    <Modal onClose={onClose} widthClass="max-w-lg">
      <div className="border-b border-rule px-5 py-3.5">
        <h2 className="text-base font-semibold text-ink">{text('userDetails.title')}</h2>
      </div>
      <div className="bg-panel p-5">
        <dl className="divide-y divide-rule text-sm">
          <DetailRow label={text('userDetails.label.fullName')}>
            {user.full_name ?? <span className="font-normal italic text-muted">{text('userDetails.notSet')}</span>}
          </DetailRow>
          <DetailRow label={text('userDetails.label.username')}>{user.username}</DetailRow>
          <DetailRow label={text('userDetails.label.email')}>
            {user.email ?? <span className="font-normal italic text-muted">{text('userDetails.none')}</span>}
          </DetailRow>
          <DetailRow label={text('userDetails.label.phone')}>
            {user.phone_number ? (
              <span className="font-mono text-xs">{user.phone_number}</span>
            ) : (
              <span className="font-normal italic text-muted">{text('userDetails.none')}</span>
            )}
          </DetailRow>
          <DetailRow label={text('userDetails.label.role')}>
            <Badge tone={roleTone(user.role)} dot={false}>
              {roleLabel(user.role)}
            </Badge>
          </DetailRow>
          <DetailRow label={text('userDetails.label.status')}>
            <span className="inline-flex flex-wrap justify-end gap-1.5">
              <OnlineBadge online={user.online} />
              {user.must_change_password && <Badge tone="pending">Must change password</Badge>}
            </span>
          </DetailRow>
          <DetailRow label={text('userDetails.label.created')}>{new Date(user.created_at).toLocaleString()}</DetailRow>
          <DetailRow label={text('userDetails.label.applications')}>
            {user.role !== 'USER' ? (
              <span className="font-normal">{text('userList.applications.all')}</span>
            ) : (user.assignedApplicationIds ?? []).length === 0 ? (
              <span className="font-normal italic text-muted">{text('userList.applications.none')}</span>
            ) : (
              <span className="inline-flex flex-wrap justify-end gap-1">
                {user.assignedApplicationIds.map((appId) => (
                  <Badge key={appId} tone="neutral" dot={false}>
                    {appNameById.get(appId) ?? `#${appId}`}
                  </Badge>
                ))}
              </span>
            )}
          </DetailRow>
        </dl>
        <div className="mt-5 flex justify-end">
          <Button variant="secondary" onClick={onClose}>
            {text('userDetails.button.close')}
          </Button>
        </div>
      </div>
    </Modal>
  );
}
