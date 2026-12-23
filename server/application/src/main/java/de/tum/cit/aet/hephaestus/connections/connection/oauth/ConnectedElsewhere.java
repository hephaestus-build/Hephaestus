package de.tum.cit.aet.hephaestus.connections.connection.oauth;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.IntegrationCatalog;
import de.tum.cit.aet.hephaestus.connections.provider.RedirectConnectionStrategy;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Finds the other workspace that holds an instance, and words the refusal for the person who tried to connect it. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ConnectedElsewhere {
    private static final Logger log = LoggerFactory.getLogger(ConnectedElsewhere.class);

    private final ConnectionRepository connections;
    private final WorkspaceSummaryQuery workspaces;
    private final AccountMembershipQuery memberships;
    private final IntegrationCatalog catalog;

    /**
     * Why {@code providerAccountId} cannot be connected to {@code workspaceId}, if another workspace holds it. The holder is
     * named only to an administrator of it; the log names it for the operator.
     */
    Optional<String> refusal(
            RedirectConnectionStrategy strategy, long workspaceId, String providerAccountId, long actorAccountId) {
        IntegrationKind kind = strategy.kind();
        String provider = catalog.displayName(kind);
        return connections
                .findAllByKindAndProviderAccountIdAndStateIn(kind, providerAccountId, Set.of(ConnectionState.ACTIVE))
                .stream()
                .map(Connection::getWorkspaceId)
                .filter(owner -> owner != workspaceId)
                .findFirst()
                .flatMap(workspaces::findById)
                .map(owner -> {
                    log.warn(
                            "Rejected {} connect: providerAccountId={} is held by workspace={}, target workspace={}",
                            kind,
                            sanitizeForLog(providerAccountId),
                            owner.id(),
                            workspaceId);
                    return memberships.isAdministrator(owner.id(), actorAccountId)
                            ? "This "
                                    + strategy.instanceNoun()
                                    + " is already connected to the Hephaestus workspace \""
                                    + owner.displayName()
                                    + "\" ("
                                    + owner.slug()
                                    + "). Disconnect "
                                    + provider
                                    + " there before you connect it here."
                            : "This "
                                    + strategy.instanceNoun()
                                    + " is already connected to another Hephaestus workspace. A workspace admin there must disconnect "
                                    + provider
                                    + " first.";
                });
    }
}
