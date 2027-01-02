package de.tum.cit.aet.hephaestus.context.integrations.github.connections;

import de.tum.cit.aet.hephaestus.context.connections.contract.SourceControlContract;

/** The account that a workspace reads with a stored GitHub token. */
@SourceControlContract
public interface GitHubTokenAccounts {

    /**
     * Records the account that GitHub named for a connection with a token that has none, so that a reconnect finds it
     * after a rename. An ID that is set stays.
     */
    void recordAccount(long workspaceId, long connectionId, long accountId, String login);
}
