package de.tum.cit.aet.hephaestus.accounts.auth.spi;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Auth-audit port for research disclosures, so {@code practices} never reaches into
 * {@code accounts.auth.audit}. The details name the disclosure, the minimum a release met and a closure, never a number
 * of participants (ADR 0125 decision 14), and no participant key, account or organisation text.
 *
 * <p>Unlike {@link WorkspaceElevationAudit}, a failed write is reported to the caller: a release
 * that cannot be audited must not be sent.
 */
public interface ResearchDisclosureAudit {
    /** @return whether the event was staged in the caller's transaction; its commit belongs to the caller */
    boolean recordRelease(
            long actingAccountId, long workspaceId, UUID disclosureId, int schemaVersion, int minimumParticipants);

    /** @return whether the event was staged in the caller's transaction; its commit belongs to the caller */
    boolean recordRemoval(long actingAccountId, long workspaceId, UUID disclosureId, @Nullable String closure);
}
