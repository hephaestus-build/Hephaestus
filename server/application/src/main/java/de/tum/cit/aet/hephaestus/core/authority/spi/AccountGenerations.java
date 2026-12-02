package de.tum.cit.aet.hephaestus.core.authority.spi;

import java.util.OptionalLong;

/**
 * The person's authorization generation (ADR 0134 decision 1). The account raises it when it leaves active, so an
 * unblock never revives work that was authorized before the block. The account module owns it.
 */
public interface AccountGenerations {

    /**
     * The account's generation while it is active, with its row share-locked until the caller's transaction ends: a
     * status change then commits after the caller. Empty when the account is not active. The lock does not wait: a
     * writer that holds the row fails the call with a {@code PessimisticLockingFailureException}, and the caller rolls
     * back and retries. MANDATORY.
     */
    OptionalLong holdActive(long accountId);
}
