package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentServers;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.PrivateReviewChoices;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import java.util.EnumSet;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class MemberWorkSources {
    private final ActiveConnections scm;
    private final DocumentServers documents;
    private final MessageTeams teams;
    private final WorkspaceWorkSources sources;
    private final PrivateReviewChoices choices;
    private final RepositoryReadAccess access;
    private final AccountIdentityQuery identities;
    private final IdentityProviderLookup providers;

    /** Only vocabulary crosses this boundary. A link to the same team does not grant access to any item. */
    Set<IntegrationKind> visible(long workspaceId, long accountId) {
        var kinds = EnumSet.noneOf(IntegrationKind.class);
        scm.findActive(workspaceId)
                .filter(source -> !access.confirmedFor(workspaceId, accountId).isEmpty())
                .ifPresent(source -> kinds.add(source.kind()));
        var links = identities.activeLinksForAccount(accountId);
        teams.findActive(workspaceId).ifPresent(team -> {
            var slack = providers.findIdsByType(IdentityProviderType.SLACK);
            if (links.stream()
                    .anyMatch(link ->
                            slack.contains(link.providerId()) && team.teamId().equals(link.providerTeamId())))
                kinds.add(IntegrationKind.SLACK);
        });
        documents.findActive(workspaceId).forEach(server -> {
            if (server.serverUrl() == null || server.teamId() == null) return;
            providers
                    .findId(IdentityProviderType.OUTLINE, server.serverUrl())
                    .filter(id -> links.stream()
                            .anyMatch(link -> id.equals(link.providerId())
                                    && server.teamId().equals(link.providerTeamId())))
                    .ifPresent(id -> kinds.add(IntegrationKind.OUTLINE));
        });
        if (sources.takesBoards(workspaceId)
                && choices.forReview(workspaceId, accountId) == PrivateReviewChoices.Answer.PERMITTED)
            kinds.add(IntegrationKind.FIGMA);
        return kinds;
    }
}
