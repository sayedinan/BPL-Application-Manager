package com.watchtower.admin.application;

import com.watchtower.admin.audit.AuditLogReader;
import com.watchtower.admin.audit.AuditWriter;
import com.watchtower.admin.common.IdempotencyService;
import com.watchtower.admin.common.SshCredentialCipher;
import com.watchtower.admin.health.ApplicationHealthConfigRepository;
import com.watchtower.admin.log.ApplicationLogLineRepository;
import com.watchtower.admin.log.LogPollingOrchestrator;
import com.watchtower.admin.notification.Notifier;
import com.watchtower.admin.security.AccessGuard;
import com.watchtower.admin.ssh.SshConnection;
import com.watchtower.admin.status.ApplicationStatusStreakRepository;
import com.watchtower.admin.status.ApplicationStatusTransitionRepository;
import com.watchtower.admin.status.StatusPollingOrchestrator;
import com.watchtower.admin.user.UserRepository;
import java.util.List;

/** Wires an ApplicationController by hand, the way Spring does, for tests that pass their own mocks. */
record ApplicationControllerFixture(
        SshCredentialCipher cipher,
        IdempotencyService idempotency,
        SshConnection ssh,
        AuditWriter auditWriter,
        LogPollingOrchestrator logPolling,
        StatusPollingOrchestrator statusPolling,
        List<Notifier> notifiers,
        AccessGuard accessGuard,
        UserRepository users,
        ApplicationRepository applications,
        ApplicationStatusStreakRepository streaks,
        ApplicationStatusTransitionRepository transitions,
        ApplicationHealthConfigRepository healthConfigs,
        ApplicationLogLineRepository logLines,
        AuditLogReader auditLogReader) {

    /** With the real script checks. */
    ApplicationController controller() {
        return controller(new ShellCheckValidator(), new PowerShellSyntaxCheck(ssh));
    }

    ApplicationController controller(ShellCheckValidator shellCheck, PowerShellSyntaxCheck powershellCheck) {
        ApplicationService service = new ApplicationService(
                cipher,
                ssh,
                auditWriter,
                accessGuard,
                applications,
                statusPolling,
                logPolling,
                shellCheck,
                powershellCheck);
        StartStopFlow startStop = new StartStopFlow(
                cipher,
                idempotency,
                ssh,
                auditWriter,
                statusPolling,
                notifiers,
                accessGuard,
                applications,
                healthConfigs);
        ApplicationStatistics statistics =
                new ApplicationStatistics(applications, streaks, transitions, auditLogReader);
        return new ApplicationController(
                service, startStop, statistics, accessGuard, statusPolling, applications, users, logLines);
    }
}
