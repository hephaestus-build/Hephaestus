package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.spi.PrivateReviewChoices;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class MemberWorkSources {
    private final ActiveConnections scm;
    private final ConnectedProvider connections;
    private final BoardSubmissions submissions;
    private final PrivateReviewChoices choices;
    private final RepositoryReadAccess access;
    private final AccountIdentityQuery identities;
    private final IdentityProviderLookup providers;

    /** Only vocabulary crosses this boundary. A link to the same team does not grant access to any item. */
    public Set<IntegrationKind> visible(long workspaceId, long accountId) {
        var kinds = EnumSet.noneOf(IntegrationKind.class);
        scm.findActive(workspaceId)
                .filter(source -> !access.confirmedFor(workspaceId, accountId).isEmpty())
                .ifPresent(source -> kinds.add(source.kind()));
        var links = identities.activeLinksForAccount(accountId);
        if (!links.isEmpty()) {
            var byId = providers.requireByIds(links.stream()
                    .map(AccountIdentityQuery.IdentityView::providerId)
                    .collect(Collectors.toSet()));
            for (var connection : connections.findLinkable(workspaceId)) {
                var team = connection.teamId();
                if (!connection.active()
                        || connection.kind().family() == IntegrationFamily.SCM
                        || team == null
                        || team.isBlank()) continue;
                if (links.stream().anyMatch(link -> {
                    var provider = byId.get(link.providerId());
                    return provider != null
                            && IntegrationKind.of(provider.type()) == connection.kind()
                            && ScmOrigin.same(provider.serverUrl(), connection.serverUrl())
                            && team.equals(link.providerTeamId());
                })) kinds.add(connection.kind());
            }
        }
        var permitted = submissions.permitted(workspaceId);
        if (!permitted.isEmpty() && choices.forReview(workspaceId, accountId) == PrivateReviewChoices.Answer.PERMITTED)
            kinds.addAll(permitted);
        return kinds;
    }
}
