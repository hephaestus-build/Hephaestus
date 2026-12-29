package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup.WorkspaceSources;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Fact;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Noun;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.WorkReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.workurl.ReviewedWorkUrls;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Resolves the workspace connections once. Only a row already admitted for this reader may be projected. */
@Component
@RequiredArgsConstructor
public class ScmReferences {
    private final WorkspaceSources connections;
    private final IntegrationManifestRegistry manifests;
    private final IdentityProviderLookup providers;
    private final WorkReferences words;

    public Page page(long workspaceId) {
        var matched = new HashMap<Long, Source>();
        var sites = connections.activeSources(workspaceId).stream()
                .collect(Collectors.groupingBy(
                        WorkspaceSources.Source::type, Collectors.groupingBy(WorkspaceSources.Source::origin)));
        for (var entry : sites.entrySet()) {
            var kind = IntegrationKind.of(entry.getKey());
            if (kind == null || kind.family() != IntegrationFamily.SCM) continue;
            var manifest = ScmManifest.find(manifests, kind);
            if (manifest.isEmpty()) continue;
            var origins = entry.getValue();
            var type = kind.scmProviderType();
            for (var provider : providers.atOrigins(type, origins.keySet())) {
                var server = type.sourceOrigin(provider.serverUrl()).orElseThrow();
                var candidates = origins.get(server);
                if (candidates == null || candidates.size() != 1) continue;
                var origin = Origin.connection(candidates.getFirst().connectionId(), kind, server);
                matched.put(provider.id(), new Source(kind, origin, server, manifest.get()));
            }
        }
        return new Page(Map.copyOf(matched), words);
    }

    private record Source(IntegrationKind kind, Origin origin, String server, ScmManifest manifest) {}

    @RequiredArgsConstructor
    public static final class Page {
        private final Map<Long, Source> sources;
        private final WorkReferences words;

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
            var source = sources.get(providerId);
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
            var source = sources.get(providerId);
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
                            || (review && source.manifest().isReviewAnchor(url.substring(url.indexOf('#') + 1))))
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
            var source = sources.get(providerId);
            if (source == null || !source.origin().equals(repository.origin())) return ProviderReference.UNAVAILABLE;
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
            var source = sources.get(providerId);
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
            var source = sources.get(providerId);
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
