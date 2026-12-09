import { useSearchParams } from 'react-router-dom';
import { AuditLogBox } from '@/app/logs/AuditLogBox';
import { Card, PageHeader } from '@/components/ui/Card';

export function LogsPage(): JSX.Element {
  const [params] = useSearchParams();
  const app = params.get('app') ?? '';

  return (
    <div className="page">
      <PageHeader title="Audit log" description="Who did what. Updates live." />

      <Card className="overflow-hidden">
        <AuditLogBox key={app} initialApp={app} />
      </Card>
    </div>
  );
}
