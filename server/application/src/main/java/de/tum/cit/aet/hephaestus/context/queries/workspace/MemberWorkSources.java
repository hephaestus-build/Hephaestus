package de.tum.cit.aet.hephaestus.context.queries.workspace;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardReviewChoices;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MemberWorkSources {
    private final IdentityProviderLookup.WorkspaceSources connections;
    private final BoardSubmissions submissions;
    private final BoardReviewChoices choices;
    private final RepositoryReadAccess access;
    private final AccountIdentityQuery identities;
    private final IdentityProviderLookup providers;

    public Map<IntegrationKind, List<ProviderReference>> visible(long workspaceId, long accountId) {
        var sources = new HashMap<IntegrationKind, List<ProviderReference>>();
        var readable = access.features(workspaceId, accountId).keySet().stream()
                .map(RepositoryReadAccess.Source::connectionId)
                .collect(Collectors.toSet());
        var links = identities.activeLinksForAccount(accountId);
        var ids =
                links.stream().map(AccountIdentityQuery.IdentityView::serverId).collect(Collectors.toSet());
        var byId = providers.requireByIds(ids);
        var current = connections.activeSources(workspaceId);
        for (var source : current) {
            var kind = IntegrationKind.of(source.type());
            if (kind == null) continue;
            // Figma has no team login. This exposes the connection for access checks, never a file.
            boolean visible = kind.equals(IntegrationKind.FIGMA)
                    || (kind.family() == IntegrationFamily.SCM
                            ? readable.contains(source.connectionId())
                            : !source.teamId().isBlank()
                                    && current.stream()
                                            .noneMatch(other -> other.connectionId() != source.connectionId()
                                                    && other.type() == source.type()
                                                    && other.origin().equals(source.origin())
                                                    && other.teamId().equals(source.teamId()))
                                    && links.stream()
                                            .anyMatch(link -> source.teamId().equals(link.providerTeamId())
                                                    && matches(byId.get(link.serverId()), source)));
            if (visible)
                sources.computeIfAbsent(kind, _ -> new ArrayList<>())
                        .add(ProviderReference.Origin.connection(source.connectionId(), kind, source.origin())
                                .tool(null, false));
        }
        var permitted = submissions.permitted(workspaceId);
        if (!permitted.isEmpty() && choices.forReview(workspaceId, accountId) == BoardReviewChoices.Answer.PERMITTED)
            permitted.forEach(kind -> sources.computeIfAbsent(kind, _ -> new ArrayList<>())
                    .add(ProviderReference.Origin.submission(kind).tool(null, false)));
        return sources;
    }

    /** The tools with a connection here, whether or not a reader sees anything of them. For the core, not for an answer. */
    public Set<IntegrationKind> connected(long workspaceId) {
        return connections.activeSources(workspaceId).stream()
                .flatMap(source -> Stream.ofNullable(IntegrationKind.of(source.type())))
                .collect(Collectors.toSet());
    }

    private static boolean matches(
            IdentityProviderLookup.@Nullable Provider provider, IdentityProviderLookup.WorkspaceSources.Source source) {
        return provider != null
                && provider.type() == source.type()
                && ScmOrigin.same(provider.serverUrl(), source.origin());
    }
}
