// The data of the Applications page.

export interface ApplicationSummary {
  id: number;
  name: string;
  online: boolean;
  startedAt: string | null;
  groupName: string | null;
}

export type ScriptType = 'BASH' | 'POWERSHELL' | 'CMD';

export interface FormState {
  name: string;
  serverIp: string;
  /** Blank means the default, 22. */
  sshPort: string;
  sshUsername: string;
  sshPassword: string;
  sshHostKeyFingerprint: string;
  scriptType: ScriptType;
  startScript: string;
  stopScript: string;
  logScript: string;
  emailStartMessage: string;
  emailStopMessage: string;
  emailExternalOnlineMessage: string;
  emailExternalOfflineMessage: string;
  smsStartMessage: string;
  smsStopMessage: string;
  smsExternalOnlineMessage: string;
  smsExternalOfflineMessage: string;
}

/** The body of a save: empty unless there is something to tell the user. */
export type SaveResult = { warning?: string } | undefined;

export const EMPTY_FORM: FormState = {
  name: '',
  serverIp: '',
  sshPort: '',
  sshUsername: '',
  sshPassword: '',
  sshHostKeyFingerprint: '',
  scriptType: 'BASH',
  startScript: '',
  stopScript: '',
  logScript: '',
  emailStartMessage: '',
  emailStopMessage: '',
  emailExternalOnlineMessage: '',
  emailExternalOfflineMessage: '',
  smsStartMessage: '',
  smsStopMessage: '',
  smsExternalOnlineMessage: '',
  smsExternalOfflineMessage: '',
};

export type TestStatus = 'untested' | 'testing' | 'confirm' | 'verified' | 'failed';

/** What the Check scripts button last found. `message` is why the check itself failed. */
export type ScriptCheckState = {
  status: 'idle' | 'checking' | 'done' | 'failed';
  findings: { script: string; line: string; message: string }[];
  warning: string | null;
  message: string | null;
};

export const IDLE_SCRIPT_CHECK: ScriptCheckState = { status: 'idle', findings: [], warning: null, message: null };

/** The operating system the server reported in a successful connection test. */
export type ServerOs = 'LINUX' | 'WINDOWS' | 'UNKNOWN';

/** The kind of server the form is for. It is not stored: it follows from the script type. */
export type ChosenOs = 'LINUX' | 'WINDOWS';

export function osOfScriptType(scriptType: ScriptType): ChosenOs {
  return scriptType === 'BASH' ? 'LINUX' : 'WINDOWS';
}

export function defaultScriptType(os: ChosenOs): ScriptType {
  return os === 'LINUX' ? 'BASH' : 'POWERSHELL';
}
