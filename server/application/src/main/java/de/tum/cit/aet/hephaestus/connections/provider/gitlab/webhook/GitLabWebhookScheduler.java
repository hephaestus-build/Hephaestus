package de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRegistrationResult;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts.SourceAccount;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Registers the webhooks that a GitLab connection should have: when it starts, and every 5 minutes if one is missing or
 * no longer needed. {@link GitLabWebhookService#checkWebhookHealth()} reads the stored ones back.
 *
 * <p>A webhook does not wait for the first discovery. The receiver stores a delivery for its connection, and a delivery
 * about a project that is not known yet makes the workspace read that project. A member or subgroup delivery that comes
 * before the group is stored can be skipped. The sync that follows reads the members and subgroups.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class GitLabWebhookScheduler {
    private final GitLabWebhookService webhooks;
    private final WorkspaceProviderAccounts accounts;

    @Async
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onActivated(ConnectionLifecycleEvent.Activated event) {
        if (event.kind() != IntegrationKind.GITLAB || !webhooks.isRegistrationEnabled()) return;
        long workspaceId = event.workspaceId();
        accounts.providerAccount(workspaceId)
                .ifPresent(account -> register(new SourceAccount(workspaceId, account.accountLogin()), false));
    }

    /**
     * Compares the stored webhooks with the monitored projects, and asks GitLab only about a workspace that misses one
     * or no longer needs one.
     */
    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT5M")
    @SchedulerLock(name = "gitlab-webhook-missing", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void registerMissing() {
        if (!webhooks.isRegistrationEnabled()) return;
        for (SourceAccount workspace : accounts.activeSourceAccounts()) {
            register(workspace, true);
        }
    }

    /** Nobody waits for the result. The next run registers what is still missing. */
    private void register(SourceAccount workspace, boolean onlyMissing) {
        try {
            if (onlyMissing && !webhooks.hasMissingHooks(workspace.id())) return;
            GitLabWebhookRegistrationResult result = webhooks.registerWebhook(workspace);
            // The first token check of a new connection runs at the same time. Its result changes the connection, and
            // a webhook that was created before that change is not kept.
            if (result.reason() == GitLabWebhookRegistrationResult.Reason.SUPERSEDED)
                result = webhooks.registerWebhook(workspace);
            if (!result.registered()) {
                log.warn("GitLab webhook not registered: workspaceId={}, reason={}", workspace.id(), result.reason());
            }
        } catch (RuntimeException e) {
            log.warn(
                    "GitLab webhook registration failed: workspaceId={}, failure={}",
                    workspace.id(),
                    e.getClass().getSimpleName());
        }
    }
}
