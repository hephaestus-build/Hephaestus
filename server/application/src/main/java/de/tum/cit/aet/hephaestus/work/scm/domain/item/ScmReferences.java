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
import de.tum.cit.aet.hephaestus.work.registry.WorkReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.workurl.ReviewedWorkUrls;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Resolves the workspace connections once. Only a row already admitted for this reader may be projected. */
@Component
@RequiredArgsConstructor
public class ScmReferences {
    private final WorkspaceSources connections;
    private final IdentityProviderLookup providers;
    private final WorkReferences words;

    public Page page(long workspaceId) {
        var matched = new HashMap<Long, Source>();
        var ambiguous = new HashSet<Long>();
        for (var site : connections.activeSources(workspaceId)) {
            if (site.kind().family() != IntegrationFamily.SCM) continue;
            providers.findByOrigin(site.kind().scmProviderType(), site.origin()).ifPresent(provider -> {
                var origin = Origin.connection(site.connectionId(), site.kind(), site.origin());
                if (matched.put(provider.id(), new Source(site.kind(), origin, site.origin())) != null)
                    ambiguous.add(provider.id());
            });
        }
        ambiguous.forEach(matched::remove);
        return new Page(Map.copyOf(matched), words);
    }

    private record Source(IntegrationKind kind, Origin origin, String server) {}

    @RequiredArgsConstructor
    public static final class Page {
        private final Map<Long, Source> sources;
        private final WorkReferences words;

        public ProviderReference repository(long providerId, long id, String path) {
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
                    null,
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
            var label = ScmItemAccess.nativeNumber(source.kind(), noun.one(), number);
            var place = repository instanceof Visible visible
                            && visible.origin().equals(source.origin())
                            && visible.kind().equals(ScmItemEvents.REPOSITORY.value())
                    ? visible.asPlace()
                    : ProviderReference.UNAVAILABLE;
            String address = null;
            if (place instanceof ProviderReference.VisiblePlace location
                    && url != null
                    && ReviewedWorkUrls.page(url)
                            .filter(page -> page.origin().equals(source.server()))
                            .flatMap(page -> ReviewedWorkUrls.workAddress(source.kind(), page))
                            .filter(found -> found.repositoryName().equals(location.path())
                                    && found.kind().equals(kind)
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

        public ProviderReference team(long providerId, long id, String name, @Nullable String slug) {
            var source = sources.get(providerId);
            if (source == null) return ProviderReference.UNAVAILABLE;
            return new Visible(
                    "AVAILABLE",
                    Long.toString(id),
                    "scm.team",
                    source.origin(),
                    new Noun("team", "teams"),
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
                long providerId, long id, String login, @Nullable String name, @Nullable String avatar) {
            var source = sources.get(providerId);
            if (source == null) return ProviderReference.UNAVAILABLE;
            return source.origin().person(Long.toString(id), login, name, avatar);
        }
    }
}
