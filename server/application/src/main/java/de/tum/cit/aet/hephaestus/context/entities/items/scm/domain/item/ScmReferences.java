package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Fact;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Noun;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.WorkReferences;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.workurl.ReviewedWorkUrls;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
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
    private final RepositoryMonitors monitors;
    private final IntegrationManifestRegistry manifests;
    private final IdentityProviderLookup providers;
    private final WorkReferences words;

    public Page page(long workspaceId) {
        var ids = connections.serverIds(workspaceId);
        var providersById = providers.requireByIds(Set.copyOf(ids.values()));
        var matched = new HashMap<Long, Map<Long, Source>>();
        ids.forEach((connection, serverId) -> {
            var provider = providersById.get(serverId);
            if (provider == null) return;
            var kind = IntegrationKind.of(provider.type());
            if (kind == null || kind.family() != IntegrationFamily.SCM) return;
            var server = provider.type().sourceOrigin(provider.serverUrl()).orElse(null);
            if (server == null) return;
            ScmManifest.find(manifests, kind)
                    .ifPresent(manifest -> matched.computeIfAbsent(serverId, ignored -> new HashMap<>())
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
            for (var monitor : monitors.repositories(workspaceId)) {
                owners.merge(monitor.id(), monitor.connectionId(), (a, b) -> a.equals(b) ? a : 0L);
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

        public Page onConnection(long id) {
            return new Page(sources, owners, words, id);
        }

        public Map<Long, Source> sources() {
            var selected = new HashMap<Long, Source>();
            for (var serverId : sources.keySet()) {
                var member = source(serverId);
                if (member != null) selected.put(serverId, member);
            }
            return Map.copyOf(selected);
        }

        /** The tool of each connected server, also of a server that several connections share. */
        public Map<Long, IntegrationKind> kinds() {
            return sources.entrySet().stream()
                    .collect(Collectors.toUnmodifiableMap(
                            Map.Entry::getKey,
                            entry -> entry.getValue().values().iterator().next().kind()));
        }

        public Set<Long> connectionIds() {
            return sources.values().stream()
                    .flatMap(group -> group.keySet().stream())
                    .collect(Collectors.toSet());
        }

        private @Nullable Source source(long serverId) {
            var candidates = sources.getOrDefault(serverId, Map.of());
            if (connectionId != null) return candidates.get(connectionId);
            return candidates.size() == 1 ? candidates.values().iterator().next() : null;
        }

        private @Nullable Source source(long serverId, ProviderReference repository) {
            if (!(repository instanceof Visible visible)) return source(serverId);
            var candidates = sources.getOrDefault(serverId, Map.of());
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

        public ProviderReference repository(long serverId, long id, String path) {
            return repository(serverId, id, path, null);
        }

        public ProviderReference repository(long serverId, long id, String path, @Nullable String url) {
            var source = source(serverId);
            if (source == null && connectionId == null) {
                var owner = owners.get(id);
                if (owner != null)
                    source = sources.getOrDefault(serverId, Map.of()).get(owner);
            }
            if (source == null || path.isBlank()) return ProviderReference.UNAVAILABLE;
            var kind = source.kind().name().equals("GITLAB") ? ScmItemEvents.PROJECT : ScmItemEvents.REPOSITORY;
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
                long serverId,
                long id,
                ItemKind kind,
                int number,
                @Nullable String title,
                @Nullable String url,
                boolean draft,
                ProviderReference repository) {
            var source = source(serverId, repository);
            if (source == null || number <= 0) return ProviderReference.UNAVAILABLE;
            var noun = words.noun(source.kind(), kind);
            var label = source.manifest().nativeNumber(kind, number);
            var place = repository instanceof Visible visible
                            && visible.origin().equals(source.origin())
                            && visible.kind()
                                    .equals(
                                            source.kind().name().equals("GITLAB")
                                                    ? ScmItemEvents.PROJECT.value()
                                                    : ScmItemEvents.REPOSITORY.value())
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
                            .flatMap(source.manifest().addresses().workAddress())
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

        public ProviderReference team(long serverId, long id, String name, @Nullable String slug) {
            var source = source(serverId);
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
                long serverId,
                long id,
                String login,
                @Nullable String name,
                @Nullable String avatar,
                @Nullable String url) {
            var source = source(serverId);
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
