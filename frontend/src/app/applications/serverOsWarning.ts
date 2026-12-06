import type { ChosenOs, ServerOs } from './types';

/** What to tell the user when the tested server's OS differs from the chosen one, or null when it fits. */
export function serverOsWarning(
  serverOs: ServerOs | null,
  chosenOs: ChosenOs,
): { message: string; switchTo: ChosenOs; buttonLabel: string } | null {
  if (serverOs === 'LINUX' && chosenOs === 'WINDOWS') {
    return {
      message: 'This server runs Linux or Unix, but Windows is selected.',
      switchTo: 'LINUX',
      buttonLabel: 'Switch to Linux',
    };
  }
  if (serverOs === 'WINDOWS' && chosenOs === 'LINUX') {
    return {
      message: 'This server runs Windows, but Linux is selected.',
      switchTo: 'WINDOWS',
      buttonLabel: 'Switch to Windows',
    };
  }
  return null;
}
