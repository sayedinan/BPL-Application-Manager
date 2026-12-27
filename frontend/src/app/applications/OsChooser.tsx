import { Button } from '@/components/ui/Button';
import { Modal } from '@/components/ui/Modal';
import { useUiText } from '@/lib/uiTextContext';
import type { ChosenOs } from './types';

/** The step before a new application: which kind of server it is for. */
export function OsChooser({
  onChoose,
  onCancel,
}: {
  onChoose: (os: ChosenOs) => void;
  onCancel: () => void;
}): JSX.Element {
  const text = useUiText();
  return (
    <Modal onClose={onCancel}>
      <div className="border-b border-rule px-5 py-3.5">
        <h2 className="text-base font-semibold text-ink">{text('applicationForm.os.title')}</h2>
      </div>
      <div className="bg-panel p-5">
        <p className="mb-3 text-sm text-muted">{text('applicationForm.os.question')}</p>
        <div className="flex flex-wrap gap-2">
          <Button type="button" onClick={() => onChoose('LINUX')}>
            {text('applicationForm.os.linux')}
          </Button>
          <Button type="button" onClick={() => onChoose('WINDOWS')}>
            {text('applicationForm.os.windows')}
          </Button>
          <Button type="button" variant="secondary" onClick={onCancel}>
            {text('applicationForm.button.cancel')}
          </Button>
        </div>
      </div>
    </Modal>
  );
}
