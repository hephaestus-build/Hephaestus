package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

/**
 * Revokes, after a database restore, every grant to use personal context in Slack direct messages (ADR 0161): the
 * restored database can hold a grant that its owner revoked after the recovery point.
 */
public interface RestoredPersonalContextGrants {
    /** @return how many grants it revoked */
    int revokeAllAgain();
}
