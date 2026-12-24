package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.cleanup.PastedTokenHolders;
import de.tum.cit.aet.hephaestus.connections.connection.Connection.StoredToken;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResource;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Whether a disconnect also ends the access token at the provider. Only a token of a bot user ends, because a person can
 * use a token of their own in other tools, and only one that no other connection needs.
 */
@Component
@RequiredArgsConstructor
class EndingTokens implements PastedTokenHolders {
    private final ConnectionRepository connections;
    private final CredentialReader credentials;
    private final RemovalCredentials removals;

    /** False also while nobody knows whose token it is, or while the token of another connection cannot be compared. */
    @Transactional(readOnly = true)
    public boolean endsWith(long connectionId, IntegrationKind kind, ConnectionConfig config) {
        var metadata = config.tokenMetadata();
        if (metadata == null || !Boolean.TRUE.equals(metadata.issuedToBot())) return false;
        StoredToken own = connections.findStoredTokens(kind.name()).stream()
                .filter(holder -> holder.getId() == connectionId)
                .findFirst()
                .orElse(null);
        String digest = own == null ? null : credentials.readTokenDigest(kind, own);
        return own != null && digest != null && !isNeededBesides(kind, own.getOrigin(), digest, Set.of(connectionId));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isStored(ProviderResource token, List<WorkspaceConnectionRef> owners) {
        return removals.removalCredential(token, owners).isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isNeededElsewhere(ProviderResource token, List<WorkspaceConnectionRef> owners) {
        return !(removals.removalCredential(token, owners).orElse(null) instanceof BearerToken stored)
                || isNeededBesides(
                        token.kind(),
                        token.origin(),
                        TokenDigest.of(stored.token()),
                        owners.stream()
                                .map(WorkspaceConnectionRef::connectionId)
                                .collect(Collectors.toSet()));
    }

    private boolean isNeededBesides(IntegrationKind kind, String origin, String digest, Set<Long> owners) {
        return connections.findNeededTokens(kind.name(), origin).stream()
                .filter(other -> !owners.contains(other.getId()))
                .map(other -> credentials.readTokenDigest(kind, other))
                .anyMatch(other -> other == null || other.equals(digest));
    }
}
