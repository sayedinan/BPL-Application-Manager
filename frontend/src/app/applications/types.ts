// The data of the Applications page.

export interface ApplicationSummary {
  id: number;
  name: string;
  online: boolean;
  startedAt: string | null;
  groupName: string | null;
}

export interface FormState {
  name: string;
  serverIp: string;
  sshUsername: string;
  sshPassword: string;
  sshHostKeyFingerprint: string;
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
  sshUsername: '',
  sshPassword: '',
  sshHostKeyFingerprint: '',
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
