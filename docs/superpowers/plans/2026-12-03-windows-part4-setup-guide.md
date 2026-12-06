# Windows Part 4: Client Server Setup Guide Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A guide that a client's server administrator can follow, without help, to prepare a Windows Server so the application manager can start, stop and read the logs of their applications over SSH.

**Architecture:** One new document, `docs/WINDOWS-SERVER-SETUP.md`, plus one row in the README docs table. No code. Behaviour is taken from the Part 2 and Part 3 plans and from the code named below, never guessed.

**Tech Stack:** Markdown; Windows Server 2012 R2–2025, Win32-OpenSSH, PowerShell 5.1.

**Spec:** conversation decisions of 2026-12-03, Windows plan Part 4. Sources: `docs/superpowers/plans/2026-12-03-windows-part2-runner.md`, `…-part3-checks.md`, `backend/src/main/java/com/watchtower/admin/health/ContractParser.java`, `health/HealthConfigRules.java`, `docs/design/HEALTH-MONITORING.md`.

## Global Constraints

- Readers are Windows administrators who do not know this codebase: plain words, numbered steps, one command block per step, and every PowerShell command run "as Administrator".
- No real IP addresses, hostnames, usernames, company or client names. Use `192.0.2.x`, `198.51.100.x` or `203.0.113.x` (documentation ranges), `<app-server-ip>`, `myapp-service`, `C:\MyApp`, `svc-appmanager`. Call the product "the application manager".
- Every command states which Windows Server versions it is for.
- Never instruct changing, forwarding or closing the RDP port or rule. Always say to keep an RDP or console session open while changing the firewall.
- `docs/design/HEALTH_CONTRACT.md` does not exist. Summarise the contract in the guide from `ContractParser.java`, and link `docs/design/HEALTH-MONITORING.md` for detail.
- Do not edit `docs/HANDOVER.md` or `docs/ARCHITECTURE.md`; other parts edit them.

## Review Focus

1. **No real identifiers**: the Task 3 IP and name grep. Must fail if any IP outside the documentation ranges, `127.0.0.1` and `0.0.0.0` appears, or the old product or company name appears.
2. **Firewall is never open to everyone**: every `New-NetFirewallRule` or `Set-NetFirewallRule` example has `-RemoteAddress`. Task 3 grep; fails on a rule without it. The MSI's default `OpenSSH-Server-In-TCP` rule (open to any address) is restricted or disabled.
3. **RDP untouched**: no command changes RDP settings or rules; the RDP registry key is only read. Task 3 grep for `PortNumber` writes, `Set-ItemProperty` on `RDP-Tcp`, or `Remove-NetFirewallRule`.
4. **Example scripts match how the app runs them**:
   - PowerShell stops at the first error, and its exit code counts.
   - cmd runs as a batch file with echo off, so `%%` is needed in `for` loops.
   - PowerShell is syntax-checked on the server at save time; cmd gets basic checks.
   Reviewer compares with the Part 2 and Part 3 Global Constraints; fails on any contradiction.
5. **Links resolve**: every relative link points to an existing file (Task 3).

---

### Task 1: Write `docs/WINDOWS-SERVER-SETUP.md`

**Files:**
- Create: `docs/WINDOWS-SERVER-SETUP.md`

**Sections, in order (each must contain at least these points):**
1. **What you need**:
   - Windows Server 2012 R2, 2016, 2019, 2022 or 2025.
   - PowerShell 5.1 (present on all of them; on 2012 R2 install WMF 5.1 if `$PSVersionTable.PSVersion` is lower).
   - A local account for the application manager.
   - Your application installed as a Windows service.
   - Its health URL reachable from the application manager's server.
2. **Install OpenSSH Server**:
   - *2012 R2 / 2016*:
     - Download the latest `OpenSSH-Win64-v*.msi` from the Win32-OpenSSH releases page on GitHub; check the release notes for supported versions.
     - First set `[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12`, then `Invoke-WebRequest`.
     - Install with `Start-Process msiexec.exe -ArgumentList '/i','<path>.msi','/qn','/l*v','C:\Temp\openssh-install.log' -Wait`, and check the log on failure.
   - *2019 / 2022*: `Add-WindowsCapability -Online -Name OpenSSH.Server~~~~0.0.1.0`. Without internet access this needs the Features on Demand media.
   - *2025*: already installed. Enable it through Server Manager or the commands below.
   - All versions:
     - `Set-Service sshd -StartupType Automatic`, `Start-Service sshd`.
     - Optional: a different port through `Port` in `C:\ProgramData\ssh\sshd_config`, then `Restart-Service sshd`. Enter the same port in the application's SSH port field.
     - Optional: `AllowUsers svc-appmanager`.
   - The default shell may stay cmd. The app works with cmd or PowerShell as the default.
3. **Account and password**:
   - A dedicated local account with a long random password (at least 20 characters), never a personal or domain admin account.
   - Starting and stopping services needs rights. The simplest is local Administrators; tighter is granting start/stop on the single service with `sc.exe sdset` (mark this as advanced).
4. **Firewall**:
   - One inbound rule for the SSH port with `-RemoteAddress <app-server-ip>`.
   - Restrict (`Set-NetFirewallRule -Name OpenSSH-Server-In-TCP -RemoteAddress <app-server-ip>`) or disable the MSI or Windows default rule.
   - The same restriction for the application's health port.
   - Keep an RDP or console session open while doing this.
5. **NAT / port forwarding** (when the application manager reaches the server from outside):
   - Choose an outside port that is not already used.
   - List the ports in use: the router's forwarding table, `Get-NetTCPConnection -State Listen | Sort-Object LocalPort`, and the RDP port read with `Get-ItemProperty 'HKLM:\SYSTEM\CurrentControlSet\Control\Terminal Server\WinStations\RDP-Tcp' -Name PortNumber`. RDP may already be on a custom port; never reuse or change it.
   - Forward only to the SSH port, limited to the application manager's address if the router allows it.
6. **Run your application as a Windows service**:
   - Why: processes started over SSH are killed when the session ends.
   - Pointers to WinSW (GitHub `winsw/winsw`) and NSSM (`nssm.cc`), and to `sc.exe create`.
   - Check: `Get-Service myapp-service`.
7. **Scripts for the application form**:
   - *PowerShell* (recommended):
     - Start `Start-Service -Name 'myapp-service'`.
     - Stop `Stop-Service -Name 'myapp-service'`.
     - Log `Get-Content -Path 'C:\MyApp\logs\app.log' -Tail 200 -Encoding UTF8`.
     - Notes: the first error stops the script; if you check native exit codes yourself, end with `exit 0`; long logic belongs in a `.ps1` file called with `& 'C:\Scripts\start.ps1'`.
   - *cmd*:
     - Start `net start myapp-service`; stop `net stop myapp-service`.
     - Note that `net start` on an already-running service returns an error.
     - Log: cmd has no "tail"; prefer PowerShell for logs.
     - Notes: runs as a batch file with echo off; use `%%i` in `for`; `%~dp0` is a temporary folder; never `pause`.
   - Both: PowerShell scripts are syntax-checked on the server when saved.
8. **Health endpoint (summary)**:
   - The URL rules from `HealthConfigRules.java` (http or https).
   - The four required JSON fields: `schemaVersion`, `status`, `timestamp`, `app.name`. Take the accepted `status` values from `HealthStatus.fromString`.
   - A minimal example body.
   - Optional sections are ignored when malformed.
   - Link to `design/HEALTH-MONITORING.md` (path relative to `docs/`).
9. **Check from the application manager**:
   - Test Connection shows a key fingerprint. Compare it with `ssh-keygen -lf C:\ProgramData\ssh\ssh_host_<type>_key.pub` for each key on the server (check which format the app shows against `SshConnectionTest`).
   - It then reports Windows. Choose PowerShell or cmd as Script type.
   - After reinstalling OpenSSH, the host keys change: run Test Connection again.
10. **Troubleshooting, layer by layer**, one command each:
    1. The service runs: `Get-Service sshd`.
    2. It listens: `Get-NetTCPConnection -LocalPort <port> -State Listen`.
    3. The firewall rule and its address filter: `Get-NetFirewallRule … | Get-NetFirewallAddressFilter`.
    4. From another LAN machine: `Test-NetConnection <server> -Port <port>`.
    5. From outside, through the forwarded port.
    6. Event log: `Get-WinEvent -LogName 'OpenSSH/Operational' -MaxEvents 20`. On Server 2016 the Message field is blank; show the data with `| Select-Object TimeCreated, @{n='Data'; e={$_.Properties.Value -join ' | '}}`.
    7. App-side messages: "fingerprint mismatch" means the keys changed or this is the wrong server; "Could not establish an SSH connection" means work through layers 1 to 5.
11. **Safety checklist**:
    - RDP port and rule untouched.
    - SSH open only to the application manager's address.
    - A dedicated account with a long password.
    - Nothing else forwarded.
    - The install log kept.

- [ ] **Step 1: Read** the sources listed in Spec, in the parts named only.
- [ ] **Step 2: Write** the guide (about 300–450 lines).

### Task 2: Link it

**Files:**
- Modify: `README.md` (docs table near line 217: add the row `| docs/WINDOWS-SERVER-SETUP.md | Preparing a client's Windows Server (OpenSSH, firewall, services, scripts) |` in the existing column style)

- [ ] **Step 1: Add the row.**

### Task 3: Checks

- [ ] **Step 1: IPs**: `rg -n "\b(?:\d{1,3}\.){3}\d{1,3}\b" docs/WINDOWS-SERVER-SETUP.md`. Only `192.0.2.`, `198.51.100.`, `203.0.113.`, `127.0.0.1` and `0.0.0.0` may appear.
- [ ] **Step 2: Names**: `rg -n -i "bpl|watchtower" docs/WINDOWS-SERVER-SETUP.md` gives no matches. Also check by eye that no hostnames, usernames or company names appear beyond the placeholders.
- [ ] **Step 3: Firewall and RDP**: every line with `New-NetFirewallRule` or `Set-NetFirewallRule` also contains `-RemoteAddress`. There is no `Set-ItemProperty` on `RDP-Tcp` and no `Remove-NetFirewallRule`.
- [ ] **Step 4: Links**: every relative link in the guide and the new README row resolves to an existing file.
- [ ] **Step 5: Record** the outputs.

**Undo:** delete `docs/WINDOWS-SERVER-SETUP.md` and remove the README row.
