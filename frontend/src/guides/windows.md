# Preparing a Windows Server for the application manager

> **Status:** current. Written for the person who runs the Windows Server, not for developers.

This guide shows how to prepare a Windows Server so the application manager can start your application, stop it and read its log over SSH. You can follow it without help. It changes nothing about Remote Desktop (RDP).

Conventions used below:

- Run every PowerShell command **as Administrator** (right-click PowerShell, "Run as administrator").
- `<app-server-ip>` is the address of the server where the application manager runs. Examples use `192.0.2.10` (a documentation address; use your own).
- `svc-appmanager` is the example account, `myapp-service` the example service, `C:\MyApp` the example folder.
- **Keep an RDP or console session open** whenever you change the firewall or the SSH settings. If a change locks you out of SSH, you can still undo it.

## 1. What you need

- Windows Server 2012 R2, 2016, 2019, 2022 or 2025.
- PowerShell 5.1. It is present on all of these versions. On 2012 R2 check with:

  ```powershell
  $PSVersionTable.PSVersion
  ```

  If the major version is lower than 5, install Windows Management Framework (WMF) 5.1 from Microsoft first.
- A local account for the application manager (section 3).
- Your application installed as a Windows service (section 6).
- The application's health URL, reachable from the server where the application manager runs (section 8).

## 2. Install OpenSSH Server

Pick the part for your Windows Server version. Then do the "All versions" part.

### Windows Server 2012 R2 and 2016

The built-in feature is not available, so use the Win32-OpenSSH installer.

1. Download the latest `OpenSSH-Win64-v*.msi` from the Win32-OpenSSH releases page on GitHub (`github.com/PowerShell/Win32-OpenSSH/releases`). Read the release notes to check that your Windows version is supported. If the server has no internet access, download the file on another computer and copy it over.

   Windows Server 2012 R2 and 2016 (only if the server downloads it itself):

   ```powershell
   [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
   Invoke-WebRequest -Uri '<url-of-the-msi>' -OutFile 'C:\Temp\OpenSSH-Win64.msi'
   ```

   The folder `C:\Temp` must exist. Use the exact link from the releases page in place of `<url-of-the-msi>`.
2. Install it with logging. Windows Server 2012 R2 and 2016:

   ```powershell
   Start-Process msiexec.exe -ArgumentList '/i','C:\Temp\OpenSSH-Win64.msi','/qn','/l*v','C:\Temp\openssh-install.log' -Wait
   ```
3. If the service does not appear, open `C:\Temp\openssh-install.log` and search for `error`. Keep this log.

### Windows Server 2019 and 2022

Windows Server 2019 and 2022:

```powershell
Add-WindowsCapability -Online -Name OpenSSH.Server~~~~0.0.1.0
```

Without internet access this needs the Features on Demand installation media.

### Windows Server 2025

OpenSSH Server is already installed. Only start it, using the commands in "All versions" below (or enable it in Server Manager).

### All versions

1. Start the service and make it start with Windows. Windows Server 2012 R2 to 2025:

   ```powershell
   Set-Service sshd -StartupType Automatic; Start-Service sshd
   ```
2. Optional: use a different port. Open `C:\ProgramData\ssh\sshd_config` in a text editor, set a line such as `Port 2222` (remove the `#` in front), then restart. Windows Server 2012 R2 to 2025:

   ```powershell
   Restart-Service sshd
   ```

   Enter the same port in the application's **SSH port** field. Use this port instead of 22 everywhere below.
3. Optional but recommended: allow only the application manager's account. Add this line to `sshd_config`, then run `Restart-Service sshd`:

   ```text
   AllowUsers svc-appmanager
   ```

The default shell may stay cmd. The application manager works with cmd or PowerShell as the default shell.

## 3. Account and password

1. Create a **dedicated local account** for the application manager. Windows Server 2012 R2 to 2025:

   ```powershell
   $pw = Read-Host -AsSecureString 'Password for svc-appmanager'
   New-LocalUser -Name 'svc-appmanager' -Password $pw -PasswordNeverExpires -UserMayNotChangePassword
   ```

   On Windows Server 2012 R2 with WMF 5.1 this works the same way. If `New-LocalUser` is not found, use the older commands instead (they ask for the password):

   ```cmd
   net user svc-appmanager * /add
   net localgroup Administrators svc-appmanager /add
   ```

   The second line is the Administrators step (see step 3, "Simplest"). `net user` has no equivalents of `-PasswordNeverExpires` and `-UserMayNotChangePassword`, so those settings are lost. You can set the first one afterwards with `wmic useraccount where name='svc-appmanager' set PasswordExpires=false` (`wmic` is deprecated but present on these servers).
2. Use a long random password: at least 20 characters. Store it in your password manager. Never use a personal account or a domain administrator account.
3. The account must be allowed to start and stop your service.
   - **Simplest:** add it to the local Administrators group. Windows Server 2012 R2 to 2025:

     ```powershell
     Add-LocalGroupMember -Group 'Administrators' -Member 'svc-appmanager'
     ```
   - **Tighter (advanced):** keep it a normal user and grant start/stop rights on the one service with `sc.exe sdset myapp-service <descriptor>`. This needs a security descriptor string (SDDL) that you must build with care: a wrong one can lock everyone out of the service. Read `sc.exe sdshow myapp-service` first and save the output so you can restore it.

## 4. Firewall

Allow the SSH port only from the application manager's server.

1. **Restrict or disable the default rule.** The Win32-OpenSSH installer (and the Windows feature) creates a rule named `OpenSSH-Server-In-TCP` that is open to every address. Windows Server 2012 R2 to 2025. Restrict it:

   ```powershell
   Set-NetFirewallRule -Name OpenSSH-Server-In-TCP -RemoteAddress <app-server-ip>
   ```

   Or, if you prefer your own rule (step 2), disable it:

   ```powershell
   Disable-NetFirewallRule -Name OpenSSH-Server-In-TCP
   ```

   If the rule does not exist, skip this step.
2. **One inbound rule for the SSH port**, limited to the application manager's address. Windows Server 2012 R2 to 2025 (change `22` if you changed the port):

   ```powershell
   New-NetFirewallRule -Name 'AppManager-SSH' -DisplayName 'App manager SSH' -Direction Inbound -Protocol TCP -LocalPort 22 -Action Allow -RemoteAddress <app-server-ip>
   ```
3. **The same limit for your application's health port**, for example 8080. Windows Server 2012 R2 to 2025:

   ```powershell
   New-NetFirewallRule -Name 'AppManager-Health' -DisplayName 'App manager health check' -Direction Inbound -Protocol TCP -LocalPort 8080 -Action Allow -RemoteAddress <app-server-ip>
   ```
4. Do not touch any rule or setting for RDP. Keep your RDP or console session open while you do this.

## 5. NAT / port forwarding

Do this only when the application manager reaches your server from outside your network (through a router or firewall that forwards ports).

1. **Choose an outside port that is not already used.** Check three places:
   - The router's forwarding table.
   - The ports the server listens on. Windows Server 2012 R2 to 2025:

     ```powershell
     Get-NetTCPConnection -State Listen | Sort-Object LocalPort | Select-Object LocalAddress, LocalPort
     ```
   - The RDP port. RDP may already run on a custom port. This command only **reads** it. Windows Server 2012 R2 to 2025:

     ```powershell
     Get-ItemProperty 'HKLM:\SYSTEM\CurrentControlSet\Control\Terminal Server\WinStations\RDP-Tcp' -Name PortNumber
     ```

   Never reuse the RDP port, and never change it or its rules.
2. Forward **only** the chosen outside port to the SSH port (22 or your own) of this server.
3. If your router allows it, limit the forwarding rule to the application manager's public address.
4. Enter the **outside** address and port in the application's form.

## 6. Run your application as a Windows service

A process started over SSH is killed when that SSH session ends. A Windows service keeps running, so your application must be a service. The application manager then starts and stops the service.

Ways to turn a program into a service:

- **WinSW**: a small wrapper driven by an XML file (GitHub `winsw/winsw`).
- **NSSM**: the Non-Sucking Service Manager (`nssm.cc`).
- `sc.exe create`: only for programs that are already written as Windows services.

Follow the documentation of the tool you pick. Then check that the service exists. Windows Server 2012 R2 to 2025:

```powershell
Get-Service myapp-service
```

The `Status` should be `Running`. Try `Stop-Service myapp-service` and `Start-Service myapp-service` once by hand.

## 7. Scripts for the application form

The application form has a **start**, a **stop** and a **log** script. Choose the **Script type** (PowerShell or cmd) first.

How the application manager runs them:

- It runs the script on the server through SSH. Long logic can still live in a file on the server that the script calls.
- When you save, PowerShell scripts are **syntax-checked on the server**. The check only parses the script (it does not run it). A syntax error is shown in the form with the script name and line, and the save is refused. cmd scripts get only basic checks (for example unbalanced parentheses, `%0`, and `pause`) and are always saved, with a warning. `pause` is flagged because it is not needed: it does not wait here and only adds "Press any key to continue" to the output.
- If the server cannot be reached for the PowerShell check, the script is saved with a warning that it was not checked.
- The **Check scripts** button in the form runs the same check without saving. For PowerShell it needs a successful Test connection first (or the saved connection when editing).

### PowerShell (recommended)

Windows Server 2012 R2 to 2025 (PowerShell 5.1):

| Script | Content |
|---|---|
| Start | `Start-Service -Name 'myapp-service'` |
| Stop | `Stop-Service -Name 'myapp-service'` |
| Log | `Get-Content -Path 'C:\MyApp\logs\app.log' -Tail 200 -Encoding UTF8` |

Notes:

- The script **stops at the first error**, and the exit code counts: an error means the start or stop failed.
- If you run programs and check their exit code yourself (`$LASTEXITCODE`), end the script with `exit 0` when everything is fine.
- Longer logic belongs in a `.ps1` file on the server. Call it like this: `& 'C:\Scripts\start.ps1'`.

### cmd

Windows Server 2012 R2 to 2025:

| Script | Content |
|---|---|
| Start | `net start myapp-service` |
| Stop | `net stop myapp-service` |

Notes:

- `net start` on a service that is already running returns an error, and so does `net stop` on a stopped one. The application manager treats that as a failure.
- A batch script's result is the exit code of its **last** command. If an earlier command fails and a later one succeeds, the script counts as successful. Stop at the first failure with `|| exit /b 1`, or end the script with `exit /b %errorlevel%` right after the command that matters:

  ```cmd
  net stop myapp-service || exit /b 1
  echo stopped
  ```
- cmd has no "tail" command, so **use PowerShell for the log script**.
- The script runs as a **batch file** with echo off. In `for` loops write `%%i`, not `%i`. A literal percent sign is `%%`. Write `echo on` if you want to see the commands.
- `%~dp0` points to a temporary copy of the script, not to your folder. Use full paths.
- Don't use `pause`: it does not wait here and only adds "Press any key to continue" to the output.
- If a cmd script is stopped by the time limit, a temporary `watchtower-*.cmd` copy can be left in the SSH account's temp folder. It is safe to delete.

## 8. Health endpoint (summary)

The application manager decides whether your application is online by calling its health URL. The details are in [`design/HEALTH-MONITORING.md`](design/HEALTH-MONITORING.md); the accepted JSON is defined by the code (`ContractParser.java`). In short:

- **URL:** it must start with `http://` or `https://` and include a host. At most 2,048 characters. An optional port must be 1 to 65535. It must not contain a user name or password; use the API key field for a key.
- **Required JSON fields.** If one of these is missing or invalid, the whole answer is rejected:
  - `schemaVersion`: text such as `1.0` (a `1.x` version).
  - `status`: one of `UP`, `DEGRADED`, `DOWN`, `UNKNOWN` (upper or lower case is accepted).
  - `timestamp`: an ISO-8601 date and time.
  - `app.name`: the name of the application.
- **Everything else is optional.** An optional section that is missing, has the wrong type or is out of range is ignored, not treated as an error. Unknown extra fields are ignored.

A minimal answer:

```json
{
  "schemaVersion": "1.0",
  "status": "UP",
  "timestamp": "2026-01-01T12:00:00Z",
  "app": { "name": "My application" }
}
```

## 9. Check from the application manager

1. In the application form press **Test Connection**. On the first test it shows the server's **SSH host key fingerprint** for you to confirm; it is saved with the application.
2. Compare it with the real keys of the server. On the server, for each host key file. Windows Server 2012 R2 to 2025:

   ```powershell
   Get-ChildItem C:\ProgramData\ssh\ssh_host_*_key.pub | ForEach-Object { ssh-keygen -lf $_.FullName }
   ```

   The application manager's fingerprint should equal the `SHA256:...` value of one of them. (The format comes from the SSH library, which prints SHA-256 fingerprints in this form by default; if yours looks different, compare the base64 part after `SHA256:`.) If none matches, stop: you may be talking to a different server.
3. Choose **PowerShell** or **cmd** as the Script type, then save. Test Connection also reports the server's operating system, and the form shows a note when the script type does not match it (for example Bash on a Windows server).
4. **After you reinstall OpenSSH, the host keys change.** Run Test Connection again so the new fingerprint is saved.

## 10. Troubleshooting, layer by layer

Work from the top. Stop at the first layer that fails.

1. **The service runs.** Windows Server 2012 R2 to 2025:

   ```powershell
   Get-Service sshd
   ```
2. **It listens on the port** (use your port in place of 22):

   ```powershell
   Get-NetTCPConnection -LocalPort 22 -State Listen
   ```
3. **The firewall rule and its address filter:**

   ```powershell
   Get-NetFirewallRule -Name 'AppManager-SSH' | Get-NetFirewallAddressFilter
   ```

   `RemoteAddress` must be the application manager's address. Also check that no other enabled rule blocks the port.
4. **From another machine on the same network.** Windows Server 2012 R2 to 2025 (on the other machine):

   ```powershell
   Test-NetConnection <server-address> -Port 22
   ```

   If this works but the application manager fails, the problem is on the way from outside (layer 5) or the address filter in layer 3 does not include the application manager.
5. **From outside, through the forwarded port.** Run the same `Test-NetConnection` from a machine outside your network, with your public address and the outside port, or ask the application manager's operator to do so. If it fails, check the router's forwarding rule.
6. **The OpenSSH event log:**

   ```powershell
   Get-WinEvent -LogName 'OpenSSH/Operational' -MaxEvents 20
   ```

   On Windows Server 2016 the Message field is blank. Show the data instead:

   ```powershell
   Get-WinEvent -LogName 'OpenSSH/Operational' -MaxEvents 20 | Select-Object TimeCreated, @{n='Data'; e={$_.Properties.Value -join ' | '}}
   ```
7. **Messages in the application manager:**
   - "SSH host key fingerprint mismatch": the host keys changed (for example after reinstalling OpenSSH) or this is the wrong server. Check section 9, then run Test Connection again only if you are sure.
   - "Could not establish an SSH connection with the supplied details": work through layers 1 to 5, then check the user name and password.

## 11. Safety checklist

- [ ] The RDP port and the RDP firewall rule are untouched.
- [ ] SSH is open only to the application manager's address (the default `OpenSSH-Server-In-TCP` rule is restricted or disabled).
- [ ] A dedicated account with a long password (20 or more characters) is used.
- [ ] Nothing else is forwarded on the router.
- [ ] The install log (`C:\Temp\openssh-install.log`) is kept (if you used the MSI).
