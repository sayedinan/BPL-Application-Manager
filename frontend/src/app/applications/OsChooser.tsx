import { Button } from '@/components/ui/Button';
import { Modal } from '@/components/ui/Modal';
import type { ChosenOs } from './types';

/** The step before a new application: which kind of server it is for. */
export function OsChooser({
  onChoose,
  onCancel,
}: {
  onChoose: (os: ChosenOs) => void;
  onCancel: () => void;
}): JSX.Element {
  return (
    <Modal onClose={onCancel}>
      <div className="border-b border-rule px-5 py-3.5">
        <h2 className="text-base font-semibold text-ink">Add Application</h2>
      </div>
      <div className="bg-panel p-5">
        <p className="mb-3 text-sm text-muted">Which kind of server does the application run on?</p>
        <div className="flex gap-2">
          <Button type="button" onClick={() => onChoose('LINUX')}>
            Linux server
          </Button>
          <Button type="button" onClick={() => onChoose('WINDOWS')}>
            Windows server
          </Button>
          <Button type="button" variant="secondary" onClick={onCancel}>
            Cancel
          </Button>
        </div>
      </div>
    </Modal>
  );
}
