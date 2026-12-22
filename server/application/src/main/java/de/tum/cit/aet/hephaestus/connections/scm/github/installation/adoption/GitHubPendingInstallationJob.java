package de.tum.cit.aet.hephaestus.connections.scm.github.installation.adoption;

import de.tum.cit.aet.hephaestus.connections.scm.github.installation.GitHubInstallationBinding;
import de.tum.cit.aet.hephaestus.connections.scm.github.installation.adoption.GitHubInstallationRequestRepository.Pending;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Gives an installation that waited for a person's connect attempt its decision after the attempt ended without it.
 * GitHub sends no second event, so nothing else reads the installation again before the next server start.
 */
@Component
@ConditionalOnServerRole
public class GitHubPendingInstallationJob {

    private static final Logger log = LoggerFactory.getLogger(GitHubPendingInstallationJob.class);

    private final GitHubInstallationRequestRepository requests;
    private final GitHubInstallationRequests gate;
    private final GitHubInstallationReader github;
    private final GitHubInstallationBinding binding;
    private final TransactionTemplate transactions;

    GitHubPendingInstallationJob(
            GitHubInstallationRequestRepository requests,
            GitHubInstallationRequests gate,
            GitHubInstallationReader github,
            GitHubInstallationBinding binding,
            PlatformTransactionManager transactionManager) {
        this.requests = requests;
        this.gate = gate;
        this.github = github;
        this.binding = binding;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT5M")
    @WorkspaceAgnostic("A pending installation belongs to no workspace yet")
    @SchedulerLock(name = "github-pending-installations", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void decidePending() {
        if (gate.awaitsDecision()) return;
        for (Pending pending : requests.findPending()) {
            long installationId = pending.installationId();
            try {
                if (!awaitsPerson(pending)) decide(installationId);
            } catch (ResponseStatusException e) {
                log.debug(
                        "Pending installation stays pending: installationId={}, reason={}",
                        installationId,
                        e.getReason());
            } catch (RuntimeException e) {
                log.warn("Failed to decide a pending installation: installationId={}", installationId, e);
            }
        }
    }

    /** The binding checks this again. Asked first, it saves a read from GitHub in every run until a person decides. */
    private boolean awaitsPerson(Pending pending) {
        return Boolean.TRUE.equals(transactions.execute(
                status -> gate.belongsToDisconnectedWorkspace(pending.accountId(), pending.accountKind())));
    }

    private void decide(long installationId) {
        GitHubInstallationReader.Installation live = github.read(installationId);
        transactions.executeWithoutResult(status -> {
            // An uninstall or a decision can commit after the list was read, and the binding makes a new workspace.
            if (!gate.admit(live.accountId(), live.kind())) return;
            gate.hold(installationId);
            if (gate.status(installationId)
                    .filter(GitHubInstallationRequestStatus.PENDING::equals)
                    .isEmpty()) return;
            binding.report(live.data(), live.repositorySelection());
        });
    }
}
