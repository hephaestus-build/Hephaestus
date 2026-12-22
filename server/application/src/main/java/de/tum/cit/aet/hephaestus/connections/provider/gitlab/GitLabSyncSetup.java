package de.tum.cit.aet.hephaestus.connections.provider.gitlab;

import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts.SourceAccount;

/** Connection work around project discovery. Only a complete discovery can open a missing group webhook. */
public interface GitLabSyncSetup {
    void rotateTokenIfNeeded(long workspaceId);

    /**
     * Whether this deployment registers webhooks now: it can sign their routes, has the GitLab webhook client and may
     * change something at a provider. A caller that finds it off has nothing to report about the connection.
     */
    boolean isRegistrationEnabled();

    GitLabWebhookRegistrationResult registerWebhook(SourceAccount workspace);

    /** What the next sync must do before reading the projects. Health checks retry refused webhooks separately. */
    HookWork beforeSync(long workspaceId);

    enum HookWork {
        NONE,
        INITIALIZE,
        RECONCILE_PROJECTS,
    }
}
