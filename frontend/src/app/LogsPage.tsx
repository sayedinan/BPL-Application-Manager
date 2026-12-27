import { useSearchParams } from 'react-router-dom';
import { AuditLogBox } from '@/app/logs/AuditLogBox';
import { Card, PageHeader } from '@/components/ui/Card';
import { useUiText } from '@/lib/uiTextContext';

export function LogsPage(): JSX.Element {
  const [params] = useSearchParams();
  const text = useUiText();
  const app = params.get('app') ?? '';

  return (
    <div className="page">
      <PageHeader title={text('menu.auditLog')} description={text('page.auditLog.description')} />

      <Card className="overflow-hidden">
        <AuditLogBox key={app} initialApp={app} />
      </Card>
    </div>
  );
}
