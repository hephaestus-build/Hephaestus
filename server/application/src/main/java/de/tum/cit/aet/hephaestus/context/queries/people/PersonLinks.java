package de.tum.cit.aet.hephaestus.context.queries.people;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery.IdentityView;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType.ProviderTeamId;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.LoginProviderQuery;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider.LinkableConnection;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Which accounts in the connected tools of a workspace its members linked. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PersonLinks {
    private final IdentityProviderLookup.WorkspaceSources sources;
    private final ConnectedProvider connections;
    private final AccountIdentityQuery identities;
    private final IdentityProviderLookup providers;
    private final LoginProviderQuery signIns;

    /** Where an account can be linked. Two connections to one server, or to one team there, are one. */
    private record Server(IdentityProviderType type, String origin, String team) {
        boolean holds(IdentityView link, IdentityProviderLookup.@Nullable Provider provider) {
            return provider != null
                    && provider.type() == type
                    && ServerAddress.same(provider.serverUrl(), origin)
                    && team.equals(link.providerTeamId());
        }
    }

    private record Named(
            IntegrationKind tool, String host, @Nullable String name) {}

    /** The links of some people, read together. */
    static final class Links {
        private final Map<Server, Named> servers;
        private final Map<Long, List<IdentityView>> links;
        private final Map<Long, IdentityProviderLookup.Provider> providers;

        private Links(
                Map<Server, Named> servers,
                Map<Long, List<IdentityView>> links,
                Map<Long, IdentityProviderLookup.Provider> providers) {
            this.servers = servers;
            this.links = links;
            this.providers = providers;
        }

        private boolean linked(long accountId, Server server) {
            return links.getOrDefault(accountId, List.of()).stream()
                    .anyMatch(link -> server.holds(link, providers.get(link.serverId())));
        }

        /** Whether a connected server of one of these tools has no linked account of this person. */
        boolean missing(long accountId, List<String> tools) {
            return servers.entrySet().stream()
                    .filter(entry ->
                            WorkPlaces.names(tools, entry.getValue().tool().name()))
                    .anyMatch(entry -> !linked(accountId, entry.getKey()));
        }
    }

    Links read(long workspaceId, Collection<Long> accountIds) {
        var names = new HashMap<Long, String>();
        for (LinkableConnection connection : connections.findLinkable(workspaceId))
            if (connection.teamName() != null) names.put(connection.id(), connection.teamName());
        var servers = new LinkedHashMap<Server, Named>();
        for (var source : sources.activeSources(workspaceId)) {
            var tool = IntegrationKind.of(source.type());
            // Without the team it is not known which account of the server belongs here.
            if (tool == null
                    || (source.teamId().isBlank()
                            && IdentityProviderType.providerTeamIdFor(
                                            source.type().name())
                                    != ProviderTeamId.NONE)) continue;
            var host = Objects.requireNonNullElse(
                    ProviderReference.Origin.connection(source.connectionId(), tool, source.origin())
                            .host(),
                    source.origin());
            servers.merge(
                    new Server(source.type(), source.origin(), source.teamId()),
                    new Named(tool, host, names.get(source.connectionId())),
                    (first, second) -> first.name() == null ? second : first);
        }
        var links = servers.isEmpty() || accountIds.isEmpty()
                ? Map.<Long, List<IdentityView>>of()
                : identities.activeLinksForAccounts(accountIds);
        Set<Long> ids = links.values().stream()
                .flatMap(List::stream)
                .map(IdentityView::serverId)
                .collect(Collectors.toSet());
        return new Links(servers, links, providers.requireByIds(ids));
    }

    /** @param self whether the reader is this person, who can then link what is missing */
    List<PersonLinkDTO> of(Links links, long accountId, boolean self) {
        var enabled = self ? signIns.enabledProviders() : List.<LoginProviderQuery.Provider>of();
        return links.servers.entrySet().stream()
                .map(entry -> {
                    var server = entry.getKey();
                    var named = entry.getValue();
                    boolean linked = links.linked(accountId, server);
                    return new PersonLinkDTO(
                            named.tool(),
                            named.host(),
                            server.team().isBlank() ? null : server.team(),
                            named.name(),
                            linked,
                            linked ? null : signIn(enabled, server));
                })
                .sorted(Comparator.comparing(PersonLinkDTO::tool)
                        .thenComparing(PersonLinkDTO::server)
                        .thenComparing(link -> Objects.requireNonNullElse(link.team(), "")))
                .toList();
    }

    private static @Nullable String signIn(List<LoginProviderQuery.Provider> enabled, Server server) {
        return enabled.stream()
                .filter(provider -> provider.type().equals(server.type().name())
                        && ServerAddress.same(provider.serverUrl(), server.origin()))
                .map(LoginProviderQuery.Provider::registrationId)
                .findFirst()
                .orElse(null);
    }
}
