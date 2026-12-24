package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection.StoredToken;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Whether a disconnect also ends the access token at the provider. Only a token of a bot user ends, because a person can
 * use a token of their own in other tools, and only one that no other active connection holds.
 */
@Component
@RequiredArgsConstructor
class EndingTokens {
    private final ConnectionRepository connections;
    private final CredentialReader credentials;

    /** False also while nobody knows whose token it is, or while the token of another connection cannot be compared. */
    @Transactional(readOnly = true)
    public boolean endsWith(long connectionId, IntegrationKind kind, ConnectionConfig config) {
        var metadata = config.tokenMetadata();
        if (metadata == null || !Boolean.TRUE.equals(metadata.issuedToBot())) return false;
        List<StoredToken> holders = connections.findStoredTokens(kind.name());
        StoredToken own = holders.stream()
                .filter(holder -> holder.getId() == connectionId)
                .findFirst()
                .orElse(null);
        String digest = own == null ? null : credentials.tokenDigest(kind, own);
        if (own == null || digest == null) return false;
        return holders.stream()
                .filter(other ->
                        other.getId() != connectionId && other.getOrigin().equals(own.getOrigin()))
                .map(other -> credentials.tokenDigest(kind, other))
                .noneMatch(other -> other == null || other.equals(digest));
    }
}
