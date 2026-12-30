package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.spi.BoardReviewChoices;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.UnlinkedToolReader;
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
    private final List<UnlinkedToolReader> unlinked;
    private final SyncConnections stored;

    public Map<IntegrationKind, List<ProviderReference>> visible(long workspaceId, long accountId) {
        var sources = new HashMap<IntegrationKind, List<ProviderReference>>();
        var readable = access.features(workspaceId, accountId).keySet().stream()
                .map(RepositoryReadAccess.Source::connectionId)
                .collect(Collectors.toSet());
        var links = identities.activeLinksForAccount(accountId);
        var ids = links.stream()
                .map(AccountIdentityQuery.IdentityView::providerId)
                .collect(Collectors.toSet());
        var byId = providers.requireByIds(ids);
        var current = connections.activeSources(workspaceId);
        for (var source : current) {
            var kind = IntegrationKind.of(source.type());
            if (kind == null) continue;
            boolean visible = kind.family() == IntegrationFamily.SCM
                    ? readable.contains(source.connectionId())
                    : !source.teamId().isBlank()
                            && current.stream()
                                    .noneMatch(other -> other.connectionId() != source.connectionId()
                                            && other.type() == source.type()
                                            && other.origin().equals(source.origin())
                                            && other.teamId().equals(source.teamId()))
                            && links.stream()
                                    .anyMatch(link -> source.teamId().equals(link.providerTeamId())
                                            && matches(byId.get(link.providerId()), source));
            if (visible)
                sources.computeIfAbsent(kind, _ -> new ArrayList<>())
                        .add(ProviderReference.Origin.connection(source.connectionId(), kind, source.origin())
                                .tool(null, false));
        }
        unlinked(workspaceId, accountId, sources);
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

    /** Nobody can link an account of such a tool, so its own reader says who may read. It must still be connected. */
    private void unlinked(long workspaceId, long accountId, Map<IntegrationKind, List<ProviderReference>> sources) {
        for (var reader : unlinked) {
            var kind = reader.kind();
            if (kind.providerType() != null) continue;
            for (var origin : reader.connections(workspaceId, accountId))
                if (isActive(workspaceId, kind, origin))
                    sources.computeIfAbsent(kind, _ -> new ArrayList<>()).add(origin.tool(null, false));
        }
    }

    private boolean isActive(long workspaceId, IntegrationKind kind, ProviderReference.Origin origin) {
        return kind.name().equals(origin.provider())
                && origin.sourceKey().matches("[1-9][0-9]{0,17}")
                && stored.findForSync(workspaceId, Long.parseLong(origin.sourceKey()))
                        .filter(source -> source.kind().equals(kind) && source.state() == ConnectionState.ACTIVE)
                        .isPresent();
    }

    private static boolean matches(
            IdentityProviderLookup.@Nullable Provider provider, IdentityProviderLookup.WorkspaceSources.Source source) {
        return provider != null
                && provider.type() == source.type()
                && ScmOrigin.same(provider.serverUrl(), source.origin());
    }
}
