import { Alert } from '@/components/ui/Alert';
import { Button } from '@/components/ui/Button';
import { Modal } from '@/components/ui/Modal';
import { PasswordInput } from '@/components/ui/PasswordInput';
import { ConnectionTest } from './ConnectionTest';
import { MessageFields } from './MessageFields';
import { ScriptCheck } from './ScriptCheck';
import { inputClass, labelClass } from './formStyles';
import { serverOsWarning } from './serverOsWarning';
import { osOfScriptType, type ScriptType } from './types';
import type { ApplicationFormController } from './useApplicationForm';

/** The New Application and Edit Application dialog. Its state lives in `useApplicationForm`. */
export function ApplicationForm({ controller }: { controller: ApplicationFormController }): JSX.Element {
  const { values: form, updateField, testStatus, isEditing, keepsStoredConnection } = controller;
  const chosenOs = osOfScriptType(form.scriptType);
  const osWarning = serverOsWarning(controller.serverOs, chosenOs);
  const canSave = testStatus === 'verified' || keepsStoredConnection;

  return (
    <Modal widthClass="max-w-xl" onClose={controller.close}>
      <form onSubmit={controller.submit} noValidate>
        <div className="border-b border-rule px-5 py-3.5">
          <h2 className="text-base font-semibold text-ink">{isEditing ? 'Edit Application' : 'New Application'}</h2>
        </div>
        <div className="bg-panel p-5">
          <div className="mb-3 flex justify-end">
            <a
              href={chosenOs === 'LINUX' ? '/guides/linux' : '/guides/windows'}
              target="_blank"
              rel="noopener noreferrer"
              className="rounded-lg border border-field/60 bg-panel px-2.5 py-1.5 text-xs font-medium text-ink transition-theme hover:bg-sunken"
            >
              Setup guide
            </a>
          </div>
          <label className="mb-3 block">
            <span className={labelClass}>Name</span>
            <input
              value={form.name}
              onChange={(e) => updateField('name', e.target.value)}
              className={inputClass}
              required
            />
          </label>

          <div className="mb-3 grid grid-cols-4 gap-3">
            <label className="col-span-3 block">
              <span className={labelClass}>Server IP</span>
              <input
                value={form.serverIp}
                onChange={(e) => updateField('serverIp', e.target.value)}
                placeholder="192.168.1.10"
                className={inputClass}
                required
              />
            </label>
            <label className="block">
              <span className={labelClass}>SSH Port</span>
              <input
                value={form.sshPort}
                onChange={(e) => updateField('sshPort', e.target.value)}
                inputMode="numeric"
                placeholder="22"
                className={inputClass}
              />
            </label>
          </div>

          <div className="mb-3 grid grid-cols-2 gap-3">
            <label className="block">
              <span className={labelClass}>SSH Username</span>
              <input
                value={form.sshUsername}
                onChange={(e) => updateField('sshUsername', e.target.value)}
                className={inputClass}
                required
              />
            </label>
            {/* div + htmlFor, not a wrapping label: a label would also trigger the eye button. */}
            <div>
              <label htmlFor="sshPassword" className={labelClass}>
                SSH Password
              </label>
              <PasswordInput
                id="sshPassword"
                value={form.sshPassword}
                onChange={(e) => updateField('sshPassword', e.target.value)}
                placeholder={keepsStoredConnection ? 'Leave empty to keep the saved password' : undefined}
                required={!keepsStoredConnection}
              />
            </div>
          </div>

          <label className="mb-3 block">
            <span className={labelClass}>SSH Host Key Fingerprint</span>
            <input
              value={form.sshHostKeyFingerprint}
              readOnly
              placeholder="Captured after a successful Test Connection"
              className={`${inputClass} cursor-default bg-sunken font-mono text-xs`}
            />
          </label>

          <ConnectionTest
            status={testStatus}
            message={controller.testMessage}
            canTest={!!(form.serverIp && form.sshUsername && form.sshPassword)}
            onTest={controller.testConnection}
          />

          <div className="mb-3 flex items-center gap-3">
            <span className="text-sm font-medium text-ink">Server: {chosenOs === 'LINUX' ? 'Linux' : 'Windows'}</span>
            <Button
              type="button"
              variant="secondary"
              onClick={() => controller.switchOs(chosenOs === 'LINUX' ? 'WINDOWS' : 'LINUX')}
            >
              Change
            </Button>
          </div>
          <label className="mb-3 block">
            <span className={labelClass}>Script type</span>
            <select
              value={form.scriptType}
              onChange={(e) => updateField('scriptType', e.target.value as ScriptType)}
              className={inputClass}
            >
              {chosenOs === 'LINUX' ? (
                <option value="BASH">Bash</option>
              ) : (
                <>
                  <option value="POWERSHELL">PowerShell</option>
                  <option value="CMD">cmd</option>
                </>
              )}
            </select>
          </label>
          {osWarning && (
            <div role="status" className="-mt-2 mb-3 flex items-center gap-3 text-xs text-warn">
              <span>{osWarning.message}</span>
              <Button type="button" variant="secondary" onClick={() => controller.switchOs(osWarning.switchTo)}>
                {osWarning.buttonLabel}
              </Button>
            </div>
          )}
          <label className="mb-3 block">
            <span className={labelClass}>Start Script</span>
            <textarea
              value={form.startScript}
              onChange={(e) => updateField('startScript', e.target.value)}
              className={`${inputClass} font-mono`}
              rows={3}
              required
            />
          </label>
          <label className="mb-3 block">
            <span className={labelClass}>Stop Script</span>
            <textarea
              value={form.stopScript}
              onChange={(e) => updateField('stopScript', e.target.value)}
              className={`${inputClass} font-mono`}
              rows={3}
              required
            />
          </label>
          <label className="mb-3 block">
            <span className={labelClass}>Log Script</span>
            <textarea
              value={form.logScript}
              onChange={(e) => updateField('logScript', e.target.value)}
              className={`${inputClass} font-mono`}
              rows={3}
              required
            />
          </label>
          <ScriptCheck controller={controller} />
          <MessageFields values={form} onChange={updateField} />

          {controller.error && <Alert className="mb-4">{controller.error}</Alert>}

          <div className="flex gap-2">
            <Button type="submit" loading={controller.submitting} disabled={!canSave}>
              {controller.submitting
                ? isEditing
                  ? 'Saving…'
                  : 'Creating…'
                : isEditing
                  ? 'Save Changes'
                  : 'Create Application'}
            </Button>
            {!canSave && <span className="self-center text-xs text-muted">Run Test Connection first.</span>}
            {isEditing && (
              <Button type="button" variant="secondary" onClick={controller.cancelEdit}>
                Cancel
              </Button>
            )}
          </div>
        </div>
      </form>
    </Modal>
  );
}
