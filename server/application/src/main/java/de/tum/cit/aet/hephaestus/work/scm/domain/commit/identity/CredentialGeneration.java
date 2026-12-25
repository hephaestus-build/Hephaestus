package de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;

/** One credential of a connection. A pause ends for its connection when the credential is replaced. */
public record CredentialGeneration(long connectionId, long generation) {
    public static CredentialGeneration of(ConnectionFencingToken fencingToken) {
        return new CredentialGeneration(fencingToken.connectionId(), fencingToken.credentialGeneration());
    }
}
