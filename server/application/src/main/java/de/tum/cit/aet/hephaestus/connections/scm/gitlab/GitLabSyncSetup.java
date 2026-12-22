package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts.SourceAccount;
import org.springframework.modulith.NamedInterface;

/** Connection work around project discovery. Only a complete discovery can open a missing group hook. */
@NamedInterface(name = "api", propagate = false)
public interface GitLabSyncSetup {
    void rotateTokenIfNeeded(long workspaceId);

    /**
     * Whether this deployment registers webhooks now: it can sign their routes, has the GitLab webhook client and may
     * change something at a provider. A caller that finds it off has nothing to report about the connection.
     */
    boolean isRegistrationEnabled();

    WebhookSetupResult registerWebhook(SourceAccount workspace);

    /** What the next sync must do before reading the projects. Health checks retry refused hooks separately. */
    HookWork beforeSync(long workspaceId);

    @NamedInterface(name = "api", propagate = false)
    enum HookWork {
        NONE,
        INITIALIZE,
        RECONCILE_PROJECTS,
    }
}
