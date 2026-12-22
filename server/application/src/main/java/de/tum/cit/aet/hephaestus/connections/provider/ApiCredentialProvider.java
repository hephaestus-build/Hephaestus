package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.Capability;
import de.tum.cit.aet.hephaestus.connections.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.access.CredentialBundle;
import java.util.Optional;

/**
 * Per-kind credential resolver.
 *
 * <p>Contract: {@link #resolve(WorkspaceConnectionRef)} returns {@link Optional#empty()} if the
 * Connection is missing OR not in {@code ACTIVE} state. Callers MUST treat this as a
 * "no auth available" signal and surface back to user / suspend retry rather than
 * crash.
 *
 * <p>The bundle is pure data. The adapter mints or renews a token itself, and declares that as
 * {@link Capability#TOKEN_REFRESH}.
 */
public interface ApiCredentialProvider {
    IntegrationKind kind();

    Optional<CredentialBundle> resolve(WorkspaceConnectionRef ref);
}
