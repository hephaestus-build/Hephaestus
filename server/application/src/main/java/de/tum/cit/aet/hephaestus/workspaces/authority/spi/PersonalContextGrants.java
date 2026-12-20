package de.tum.cit.aet.hephaestus.workspaces.authority.spi;

import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;

/**
 * A person's grant to use their personal context in the direct messages of one Slack binding (ADR 0161). The Slack
 * integration owns it. Sending a message, a reaction or model output never creates one.
 */
public interface PersonalContextGrants {

    /**
     * The generation of the account's active grant for this binding and linked Slack user, with the grant row
     * share-locked until the caller's transaction ends, so a revocation commits after the caller. Missing without an
     * active grant under the current terms. The lock does not wait: {@link Hold.Busy} while a writer holds the row. A
     * generation is never 0 and never repeats while the database runs. A restore from a backup rewinds the sequence, so
     * recovery revokes every grant and gives each a new generation before any access. MANDATORY.
     */
    Hold<Long> holdActive(long accountId, long workspaceId, long connectionId, String teamId, String slackUserId);
}
