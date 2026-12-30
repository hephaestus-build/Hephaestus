package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Fact;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Noun;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.WorkReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workurl.ReviewedWorkUrls;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Resolves the workspace connections once. Only a row already admitted for this reader may be projected. */
@Component
@RequiredArgsConstructor
public class ScmReferences {
    private final RepositorySources connections;
    private final RepositoryRepository repositories;
    private final IntegrationManifestRegistry manifests;
    private final IdentityProviderLookup providers;
    private final WorkReferences words;

    public Page page(long workspaceId) {
        var ids = connections.providerIds(workspaceId);
        var providersById = providers.requireByIds(Set.copyOf(ids.values()));
        var matched = new HashMap<Long, Map<Long, Source>>();
        ids.forEach((connection, providerId) -> {
            var provider = providersById.get(providerId);
            if (provider == null) return;
            var kind = IntegrationKind.of(provider.type());
            if (kind == null || kind.family() != IntegrationFamily.SCM) return;
            var server = provider.type().sourceOrigin(provider.serverUrl()).orElse(null);
            if (server == null) return;
            ScmManifest.find(manifests, kind)
                    .ifPresent(manifest -> matched.computeIfAbsent(providerId, ignored -> new HashMap<>())
                            .put(
                                    connection,
                                    new Source(
                                            connection,
                                            kind,
                                            Origin.connection(connection, kind, server),
                                            server,
                                            manifest)));
        });
        var owners = new HashMap<Long, Long>();
        if (matched.values().stream().anyMatch(sources -> sources.size() > 1)) {
            for (var monitor : repositories.findMonitoredRepositories(workspaceId)) {
                owners.merge(monitor.getId(), monitor.getConnectionId(), (a, b) -> a.equals(b) ? a : 0L);
            }
        }
        return new Page(matched, owners, words, null);
    }

    public record Source(long connectionId, IntegrationKind kind, Origin origin, String server, ScmManifest manifest) {
        public @Nullable String pageUrl(String path) {
            return Page.exactPage(this, path, server + "/" + path);
        }
    }

    @RequiredArgsConstructor
    public static final class Page {
        private final Map<Long, Map<Long, Source>> sources;
        private final Map<Long, Long> owners;
        private final WorkReferences words;
        private final @Nullable Long connectionId;

        /** Keep the grant for lookup, but use its public alias on every reference, including people and places. */
        public Page published(SystemSecrets secrets) {
            var groups = new HashMap<Long, Map<Long, Source>>();
            sources.forEach((provider, imports) -> {
                var entries = new HashMap<Long, Source>();
                imports.forEach((id, source) -> entries.put(
                        id,
                        new Source(
                                id,
                                source.kind(),
                                source.origin().published(secrets),
                                source.server(),
                                source.manifest())));
                groups.put(provider, entries);
            });
            return new Page(groups, owners, words, connectionId);
        }

        public Page onConnection(long id) {
            return new Page(sources, owners, words, id);
        }

        public Map<Long, Source> sources() {
            var selected = new HashMap<Long, Source>();
            for (var providerId : sources.keySet()) {
                var member = source(providerId);
                if (member != null) selected.put(providerId, member);
            }
            return Map.copyOf(selected);
        }

        public Set<Long> connectionIds() {
            return sources.values().stream()
                    .flatMap(group -> group.keySet().stream())
                    .collect(Collectors.toSet());
        }

        private @Nullable Source source(long providerId) {
            var candidates = sources.getOrDefault(providerId, Map.of());
            if (connectionId != null) return candidates.get(connectionId);
            return candidates.size() == 1 ? candidates.values().iterator().next() : null;
        }

        private @Nullable Source source(long providerId, ProviderReference repository) {
            if (!(repository instanceof Visible visible)) return source(providerId);
            var candidates = sources.getOrDefault(providerId, Map.of());
            for (var entry : candidates.entrySet()) {
                if ((connectionId == null || connectionId.equals(entry.getKey()))
                        && entry.getValue().origin().equals(visible.origin())) return entry.getValue();
            }
            return null;
        }

        private static @Nullable String exactPage(Source source, String path, @Nullable String url) {
            if (url == null || url.contains("?") || url.contains("#")) return null;
            return ReviewedWorkUrls.page(url)
                            .filter(page -> page.origin().equals(source.server())
                                    && String.join("/", page.segments()).equals(path))
                            .isPresent()
                    ? url
                    : null;
        }

        public ProviderReference repository(long providerId, long id, String path) {
            return repository(providerId, id, path, null);
        }

        public ProviderReference repository(long providerId, long id, String path, @Nullable String url) {
            var source = source(providerId);
            if (source == null && connectionId == null) {
                var owner = owners.get(id);
                if (owner != null)
                    source = sources.getOrDefault(providerId, Map.of()).get(owner);
            }
            if (source == null || path.isBlank()) return ProviderReference.UNAVAILABLE;
            var kind = ScmItemEvents.REPOSITORY;
            return new Visible(
                    "AVAILABLE",
                    Long.toString(id),
                    kind.value(),
                    source.origin(),
                    words.noun(source.kind(), kind),
                    null,
                    path.substring(path.lastIndexOf('/') + 1),
                    path,
                    exactPage(source, path, url),
                    null,
                    null,
                    null,
                    null);
        }

        public ProviderReference work(
                long providerId,
                long id,
                ItemKind kind,
                int number,
                @Nullable String title,
                @Nullable String url,
                boolean draft,
                ProviderReference repository) {
            var source = source(providerId, repository);
            if (source == null || number <= 0) return ProviderReference.UNAVAILABLE;
            var noun = words.noun(source.kind(), kind);
            var label = source.manifest().nativeNumber(kind, number);
            var place = repository instanceof Visible visible
                            && visible.origin().equals(source.origin())
                            && visible.kind().equals(ScmItemEvents.REPOSITORY.value())
                    ? visible.asPlace()
                    : ProviderReference.UNAVAILABLE;
            boolean review = kind.equals(ScmItemEvents.PULL_REQUEST_REVIEW);
            var parent = review ? ScmItemEvents.PULL_REQUEST : kind;
            String address = null;
            if (place instanceof ProviderReference.VisiblePlace location
                    && url != null
                    && !url.contains("?")
                    && (!url.contains("#")
                            || (review
                                    && source.manifest()
                                            .addresses()
                                            .isReviewAnchor(url.substring(url.indexOf('#') + 1))))
                    && ReviewedWorkUrls.page(url)
                            .filter(page -> page.origin().equals(source.server()))
                            .flatMap(source.manifest()::workAddress)
                            .filter(found -> found.repositoryName().equals(location.path())
                                    && found.kind().equals(parent)
                                    && found.number() == number)
                            .isPresent()) address = url;
            return new Visible(
                    "AVAILABLE",
                    Long.toString(id),
                    kind.value(),
                    source.origin(),
                    noun,
                    label,
                    title,
                    null,
                    address,
                    null,
                    null,
                    draft ? List.of(new Fact("DRAFT", "Draft")) : null,
                    place);
        }

        ProviderReference file(long providerId, long id, String path, Visible repository) {
            var source = source(providerId, repository);
            if (source == null) return ProviderReference.UNAVAILABLE;
            var kind = ScmItemEvents.FILE;
            return new Visible(
                    "AVAILABLE",
                    Long.toString(id),
                    kind.value(),
                    source.origin(),
                    words.noun(source.kind(), kind),
                    null,
                    path.substring(path.lastIndexOf('/') + 1),
                    path,
                    null,
                    null,
                    null,
                    null,
                    repository.asPlace());
        }

        public ProviderReference team(long providerId, long id, String name, @Nullable String slug) {
            var source = source(providerId);
            if (source == null) return ProviderReference.UNAVAILABLE;
            return new Visible(
                    "AVAILABLE",
                    Long.toString(id),
                    "scm.team",
                    source.origin(),
                    new Noun(
                            source.manifest().teamName().one(),
                            source.manifest().teamName().many()),
                    null,
                    name,
                    slug,
                    null,
                    null,
                    null,
                    null,
                    null);
        }

        public ProviderReference person(
                long providerId,
                long id,
                String login,
                @Nullable String name,
                @Nullable String avatar,
                @Nullable String url) {
            var source = source(providerId);
            if (source == null) return ProviderReference.UNAVAILABLE;
            return source.origin()
                    .person(
                            Long.toString(id),
                            login,
                            name,
                            avatar,
                            login.contains("/") ? null : exactPage(source, login, url));
        }
    }
}
