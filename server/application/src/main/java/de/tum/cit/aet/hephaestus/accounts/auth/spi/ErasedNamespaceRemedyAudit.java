package de.tum.cit.aet.hephaestus.accounts.auth.spi;

/**
 * Cross-module port: record an instance admin's removal of a login that an earlier person erasure left on a purged
 * personal workspace, on the auth-event trail, in the transaction that erases it (#6172). The details hold the count
 * of erased connections only, never the login.
 */
public interface ErasedNamespaceRemedyAudit {
    /** @return whether the event is staged; the caller rolls its change back otherwise */
    boolean remedied(long actingAccountId, long workspaceId, int erasedConnections);
}
