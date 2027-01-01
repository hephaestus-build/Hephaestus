package de.tum.cit.aet.hephaestus.accounts.account.authority.spi;

import java.util.OptionalLong;

/**
 * The person's authorization generation (ADR 0134 decision 1). The account raises it when it leaves active and when it
 * loses an identity link, so an unblock or a relink never revives work that was authorized before. The account module
 * owns it.
 */
public interface AccountGenerations {

    /**
     * The account's generation while it is active, read without a lock: for a recheck that refuses work once the
     * generation moved on. Empty when the account is not active.
     */
    OptionalLong active(long accountId);

    /**
     * The account's generation while it is active, with its row share-locked until the caller's transaction ends: a
     * status change then commits after the caller. Missing when the account is not active. The lock does not wait:
     * {@link Hold.Busy} while a writer holds the row. MANDATORY.
     */
    Hold<Long> holdActive(long accountId);

    /**
     * {@link #holdActive}, then whether the account holds the exact active link to the provider subject in that team. An
     * unlink raises the generation under the same row, so it commits after the caller. Missing without the link.
     * MANDATORY.
     */
    Hold<Long> holdLinked(long accountId, long serverId, String subject, String providerTeamId);
}
