# Linux server setup

> **Status:** current. Written for the person who runs the Linux server, not for developers.

This guide shows how to prepare a Linux server so the application manager can start your application, stop it and read its log over SSH. You can follow it without help.

Conventions used below:

- Run the commands in a terminal on the Linux server, as a user who may use `sudo`.
- `<app-server-ip>` is the address of the server where the application manager runs. Examples use `192.0.2.10` (a documentation address; use your own).
- `svc-appmanager` is the example account, `myapp` the example systemd service, `/var/log/myapp/app.log` the example log file.
- **Keep one SSH session (or the console) open** whenever you change the firewall or the SSH settings, and test from a second window. If a change locks you out, you can still undo it from the open session.

## 1. What you need

- A Linux server with OpenSSH server (`sshd`) running. Check with:

  ```bash
  systemctl status ssh || systemctl status sshd
  ```

  The service is called `ssh` on Debian and Ubuntu, and `sshd` on RHEL, Rocky, AlmaLinux, Fedora and SUSE.
- A `sudo` command and a systemd-based system (the examples use `systemctl` and `journalctl`).
- Your application installed as a systemd service (section 3).
- The application's health URL, reachable from the server where the application manager runs (section 6).

## 2. SSH account and host key

### Create a dedicated account

1. Create a **dedicated account** for the application manager:

   ```bash
   sudo adduser svc-appmanager          # Debian, Ubuntu
   sudo useradd -m -s /bin/bash svc-appmanager && sudo passwd svc-appmanager   # RHEL family
   ```

2. Use a long random password: at least 20 characters. Store it in your password manager. Never use a personal account or `root`.
3. The application manager signs in with **a password**, not with an SSH key. Password login must therefore be allowed for this account. Check the current setting:

   ```bash
   sudo sshd -T | grep -i -E 'passwordauthentication|allowusers'
   ```

   If it prints `passwordauthentication yes`, you are done. If it prints `no`, do not turn password login on for everybody. Allow it only for this account by adding a `Match User` block at the **end** of `/etc/ssh/sshd_config` (or in a new file in `/etc/ssh/sshd_config.d/`; a `Match` block must come after all general settings):

   ```text
   Match User svc-appmanager
       PasswordAuthentication yes
   ```

   Check the file and reload (use `sshd` instead of `ssh` on the RHEL family):

   ```bash
   sudo sshd -t && sudo systemctl reload ssh
   ```

   `sshd -t` prints nothing when the file is correct. Do not reload if it prints an error.
4. Optional but recommended: allow only the application manager's account (plus your own administrator account, so you do not lock yourself out). Add this line **before** any `Match` block, then check and reload as above:

   ```text
   AllowUsers svc-appmanager your-admin-user
   ```

5. Optional: use a different port with a line such as `Port 2222` in `sshd_config`. Enter the same port in the application's **SSH port** field, and use it instead of 22 everywhere below.

### Read the host key fingerprint

The application manager **pins the server's host key**. On the first Test Connection it shows you the server's SSH host key fingerprint to confirm, and saves it with the application. From then on it connects only when the server presents exactly that key, and it checks this **before** it sends the password. If the key does not match, the password is never sent.

The fingerprint is shown in the common `SHA256:...` form (a base64 value, the same form `ssh-keygen` prints). To read the real fingerprints on the server, run:

```bash
for f in /etc/ssh/ssh_host_*_key.pub; do ssh-keygen -lf "$f"; done
```

Or one key at a time, for example:

```bash
ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub
ssh-keygen -lf /etc/ssh/ssh_host_ecdsa_key.pub
ssh-keygen -lf /etc/ssh/ssh_host_rsa_key.pub
```

The fingerprint shown by the application manager must equal the `SHA256:...` value of **one** of these lines. A server may offer several key types; the application manager saves the one it was shown. If none matches, stop: you may be talking to a different server.

## 3. Run your application as a systemd service

A process started over SSH is killed when that SSH session ends. A systemd service keeps running, so your application must be a service. The application manager then starts and stops the service.

A minimal unit file, `/etc/systemd/system/myapp.service`:

```ini
[Unit]
Description=My application
After=network.target

[Service]
User=myapp
WorkingDirectory=/opt/myapp
ExecStart=/opt/myapp/bin/myapp
Restart=on-failure

[Install]
WantedBy=multi-user.target
```

Load it, enable it at boot and try it once by hand:

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now myapp
systemctl status myapp --no-pager
sudo systemctl stop myapp
sudo systemctl start myapp
```

The status should be `active (running)`.

## 4. Scripts for the application form

The application form has a **start**, a **stop** and a **log** script. When you add the application, choose **Linux server** as the server type; the **Script type** is **Bash**.

### Example scripts

| Script | Content |
|---|---|
| Start | `sudo -n systemctl start myapp` |
| Stop | `sudo -n systemctl stop myapp` |
| Log | `journalctl -u myapp -n 50 --no-pager` |

If your application writes to a log file instead of the journal, use for the log script:

```bash
tail -n 50 /var/log/myapp/app.log
```

`-n` after `sudo` means "never ask for a password". If the sudo rule below is missing, the script fails at once instead of hanging.

The account `svc-appmanager` must be allowed to read the log. For the journal, add it to the `systemd-journal` group (`sudo usermod -aG systemd-journal svc-appmanager`); for a log file, check that the file is readable by this account (`sudo -u svc-appmanager tail -n 1 /var/log/myapp/app.log`).

### Allow exactly these commands with sudo

Do not give the account full `sudo` rights. Create a rule that allows only the start and stop commands, without a password. Always edit with `visudo`, which checks the syntax (a broken sudoers file can lock out `sudo` for everybody):

```bash
sudo visudo -f /etc/sudoers.d/appmanager
```

Put exactly these lines in the file (find the real path of `systemctl` with `command -v systemctl`; it is `/usr/bin/systemctl` on most current systems and `/bin/systemctl` on some older ones):

```text
svc-appmanager ALL=(root) NOPASSWD: /usr/bin/systemctl start myapp, /usr/bin/systemctl stop myapp
```

Test it as the account:

```bash
sudo -u svc-appmanager sudo -n systemctl start myapp && echo OK
sudo -u svc-appmanager sudo -n systemctl restart myapp     # must be refused
```

If you use another command in a script (for example `restart`), add exactly that command to the rule. Adding a wildcard such as `systemctl *` would allow stopping any service, so list the commands one by one.

### How the application manager runs them

- The script text is sent to the server through SSH and run by the account's shell (as set in `/etc/passwd`), not as a login shell, so `.bash_profile` is not read. Make sure that shell is bash (`/bin/bash`, as in the `useradd` example above). A script run by `sh` or `dash` may behave differently. Error output (stderr) is not shown in the app; when a script fails, run it by hand on the server to see why.
- The **exit code** decides the result. Exit code `0` means success, anything else means failure.
- Bash does **not** stop at the first error by default, and the result is the exit code of the **last** command. If an earlier command fails but a later one succeeds, the script still counts as successful. Put this at the top of start and stop scripts so they stop at the first error:

  ```bash
  set -e
  ```

  For a script of several lines you may also use `set -eu -o pipefail`. Do this for start and stop; the log script is usually a single command.
- Each start or stop script has a **time limit of 120 seconds**. A script that runs longer is stopped and counts as failed. The service itself may keep starting on its own; do not wait inside the script for a long start-up. `systemctl start` returns when systemd has started the service, which is normally fast.
- Longer logic can live in a file on the server that the script calls, for example `sudo -n /opt/myapp/bin/restart.sh`. Then the sudoers rule must allow exactly that file, and the file must be owned by `root` and not writable by others.

### What happens when you save (ShellCheck)

When you save the application, every script is checked with **ShellCheck**, a tool that finds mistakes in Bash scripts. It runs on the application manager's own server (it does not log in to your server for this).

- If ShellCheck finds an **error**, the save is refused. The form shows the line number and the message for each finding. Fix the script and save again. Warnings and hints of lower severity do not block the save.
- If ShellCheck is **not available** on the application manager's server, or did not answer in time, the scripts are **saved without checking**, and the form shows the note "Script validation unavailable: saved without checking." The application is then saved, but a mistake in a script is only found when the script runs. Test the scripts by hand, or ask the operator of the application manager to install ShellCheck.
- The **Check scripts** button in the form runs the same ShellCheck check without saving.

## 5. Firewall

Allow the SSH port and the application's health port **only from the application manager's server**. Never open SSH to the whole internet.

**Before you start:** keep your own SSH session open, and make sure your own address is allowed to reach SSH. A rule that allows SSH only from the application manager's address blocks you if you work from somewhere else. Add a rule for your own address, or work from the console, before you enable or reload anything. Test the new rules from a **second** window before you close the first.

Use the part that matches your system. Use your own SSH port in place of `22`, and the health port of your application (for example `8080`).

### ufw (Debian, Ubuntu)

```bash
sudo ufw allow from <app-server-ip> to any port 22 proto tcp
sudo ufw allow from <app-server-ip> to any port 8080 proto tcp
sudo ufw status numbered
```

Check the list. If there is already a general rule such as `22/tcp ALLOW Anywhere` or `OpenSSH ALLOW Anywhere`, that rule opens SSH to everyone. Delete it with `sudo ufw delete <number>` only after you have confirmed, from a second window, that the new rule works. If ufw is not enabled yet, add the rule for your own address too, before running `sudo ufw enable`.

### firewalld (RHEL, Rocky, AlmaLinux, Fedora, SUSE)

```bash
sudo firewall-cmd --permanent --add-rich-rule='rule family="ipv4" source address="<app-server-ip>" port port="22" protocol="tcp" accept'
sudo firewall-cmd --permanent --add-rich-rule='rule family="ipv4" source address="<app-server-ip>" port port="8080" protocol="tcp" accept'
sudo firewall-cmd --reload
sudo firewall-cmd --list-all
```

The zone may already allow the `ssh` service for everybody. Look at `services:` in the output. If `ssh` is listed, it is open to all addresses. Remove it with `sudo firewall-cmd --permanent --remove-service=ssh` followed by `sudo firewall-cmd --reload`, **only after** you have tested from a second window that the new rule works and that your own access is still possible.

### NAT / port forwarding

Do this only when the application manager reaches your server from outside your network (through a router or firewall that forwards ports). Pick an outside port that no other service uses, forward **only** that port to the SSH port of this server, and limit the rule to the application manager's public address if your router allows it. Enter the **outside** address and port in the application's form.

## 6. Health endpoint (summary)

The application manager decides whether your application is online by calling its health URL. In short:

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

You can test the endpoint from the application manager's server (or any machine your firewall allows):

```bash
curl -s http://<server-address>:8080/health
```

## 7. Check from the application manager

1. In the application form choose the server type **Linux server** and the script type **Bash**, then press **Test Connection**. On the first test it shows the server's **SSH host key fingerprint** for you to confirm; it is saved with the application.
2. Compare it with the real keys of the server (section 2). If none matches, stop.
3. Test Connection also reports the server's operating system, and the form shows a note when the script type does not match it (for example when Windows was chosen for a Linux server), with a button to switch.
4. **If the host keys change** (for example after you reinstall the server or the SSH server), the application manager refuses to connect with "SSH host key fingerprint mismatch". If you are sure that the change is yours, run Test Connection again so the new fingerprint is saved.

## 8. Troubleshooting, layer by layer

Work from the top. Stop at the first layer that fails.

1. **The service runs:** `systemctl status ssh` (or `sshd`).
2. **It listens on the port:** `sudo ss -tlnp | grep ':22 '` (use your port).
3. **The firewall allows the application manager's address:** `sudo ufw status numbered` or `sudo firewall-cmd --list-all`. Also check for another rule that blocks the port.
4. **From another machine on the same network:** `nc -zv <server-address> 22`. If this works but the application manager fails, the problem is on the way from outside, or the firewall rule does not include the application manager's address.
5. **From outside, through the forwarded port:** run the same test from outside your network with your public address and the outside port, or ask the application manager's operator to do so. If it fails, check the router's forwarding rule.
6. **The SSH log:** `sudo journalctl -u ssh -n 50 --no-pager` (or `-u sshd`). On some systems the log is `/var/log/auth.log` or `/var/log/secure`. "Failed password" means a wrong password or `PasswordAuthentication` is off for this account (section 2); "not allowed" points to `AllowUsers`.
7. **Messages in the application manager:**
   - "SSH host key fingerprint mismatch": the host keys changed or this is the wrong server. Check section 2, then run Test Connection again only if you are sure.
   - "Could not establish an SSH connection with the supplied details": work through layers 1 to 5, then check the user name and password.
   - A start or stop that fails: run the same script by hand as `svc-appmanager` (`sudo -u svc-appmanager -i`, then the script) and read the output. A sudo rule that is missing shows as "a password is required".

## 9. Safety checklist

- [ ] A dedicated account (`svc-appmanager`) with a long password (20 or more characters) is used, and its shell is bash.
- [ ] Password login is allowed for this account only (a `Match User` block if it is off globally).
- [ ] The sudoers rule (`/etc/sudoers.d/appmanager`) lists only the exact start and stop commands, and was written with `visudo`.
- [ ] SSH and the health port are open only to the application manager's address; no general "allow from anywhere" rule for SSH remains.
- [ ] You tested the new firewall rules from a second window before closing your own session.
- [ ] The host key fingerprint shown by Test Connection equals one of the `ssh-keygen -lf` values on the server.
- [ ] The application runs as a systemd service, and start, stop and log work by hand.
- [ ] Start and stop scripts begin with `set -e`, and finish well within 120 seconds.
- [ ] The health endpoint answers with the JSON above.
- [ ] Nothing else is forwarded on the router.
