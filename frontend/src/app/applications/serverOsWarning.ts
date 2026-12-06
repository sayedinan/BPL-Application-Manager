import type { FormState, ServerOs } from './types';

/** A note for when the server's operating system does not fit the script type, or null when it does. */
export function serverOsWarning(serverOs: ServerOs | null, scriptType: FormState['scriptType']): string | null {
  if (serverOs === 'WINDOWS' && scriptType === 'BASH') {
    return 'This server runs Windows, but the script type is Bash.';
  }
  if (serverOs === 'LINUX' && scriptType === 'POWERSHELL') {
    return 'This server runs Linux or Unix, but the script type is PowerShell.';
  }
  if (serverOs === 'LINUX' && scriptType === 'CMD') {
    return 'This server runs Linux or Unix, but the script type is cmd.';
  }
  return null;
}
