package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.PastedTokenHolders;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection.StoredToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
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
    private final ConnectionsOfOrganization organization;
    private final CredentialReader credentials;
    private final RemovalCredentials removals;

    /** False also while nobody knows whose token it is, or while the token of another connection cannot be compared. */
    @Transactional(readOnly = true)
    public boolean endsWith(long workspaceId, long connectionId, IntegrationKind kind, ConnectionConfig config) {
        var metadata = config.tokenMetadata();
        if (metadata == null || !Boolean.TRUE.equals(metadata.issuedToBot())) return false;
        StoredToken own = connections.findStoredTokens(workspaceId, kind.name()).stream()
                .filter(holder -> holder.getId() == connectionId)
                .findFirst()
                .orElse(null);
        String digest = own == null ? null : credentials.readTokenDigest(kind, own);
        return own != null
                && digest != null
                && !isNeeded(
                        kind, Set.of(connectionId), other -> other.getId() != connectionId, own.getOrigin(), digest);
    }

    /**
     * Names what an admin confirms with a disconnect. The answer about the token is part of it: it can change while the
     * lifecycle stays, and nobody may end a token whose end the page did not announce.
     */
    static String disconnectTag(long lifecycleGeneration, boolean tokenEnds) {
        return tokenEnds ? lifecycleGeneration + "-token-ends" : Long.toString(lifecycleGeneration);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isStored(ProviderResource token, List<WorkspaceConnectionRef> owners) {
        return removals.removalCredential(token, owners).isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isNeededElsewhere(ProviderResource token, List<WorkspaceConnectionRef> owners) {
        if (!(removals.removalCredential(token, owners).orElse(null) instanceof BearerToken stored)) return true;
        String digest = TokenDigest.of(stored.token());
        Set<Long> ended =
                owners.stream().map(WorkspaceConnectionRef::connectionId).collect(Collectors.toSet());
        // An owner that is active again counts: a server that does not know this removal can have connected it.
        return isNeeded(token.kind(), ended, _ -> true, token.origin(), digest);
    }

    private boolean isNeeded(
            IntegrationKind kind, Set<Long> owners, Predicate<StoredToken> counts, String origin, String digest) {
        return organization.any(
                kind,
                workspace -> connections.findNeededTokens(workspace, kind.name(), owners).stream()
                        .filter(counts)
                        .anyMatch(holder -> canHold(holder, kind, origin, digest)));
    }

    /**
     * An equal digest proves the same token, also if the two connections name its server differently. A token that nobody
     * can read may be the same one if its server is the same or unknown.
     */
    private boolean canHold(StoredToken holder, IntegrationKind kind, String origin, String digest) {
        String held = credentials.readTokenDigest(kind, holder);
        return held == null
                ? origin.equals(Objects.requireNonNullElse(holder.getOrigin(), origin))
                : held.equals(digest);
    }
}
