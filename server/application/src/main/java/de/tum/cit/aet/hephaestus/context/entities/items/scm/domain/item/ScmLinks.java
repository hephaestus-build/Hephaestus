package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.workurl.ReviewedWorkUrls;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriUtils;

@Component
@RequiredArgsConstructor
public final class ScmLinks {
    private final IntegrationManifestRegistry manifests;

    private Optional<ScmManifest> manifest(Visible work) {
        return ScmManifest.find(
                manifests, IntegrationKind.fromName(work.origin().provider()));
    }

    private @Nullable String repository(ProviderReference source) {
        if (!(source instanceof Visible work)
                || !(work.place() instanceof ProviderReference.VisiblePlace repo)
                || repo.url() == null
                || !repo.origin().equals(work.origin())) return null;
        return manifest(work)
                .map(tool -> repo.url() + tool.addresses().repositorySuffix())
                .orElse(null);
    }

    public @Nullable String commit(ProviderReference work, @Nullable String sha) {
        var base = repository(work);
        return base == null || sha == null || !sha.matches("[0-9a-f]{40}|[0-9a-f]{64}") ? null : base + "commit/" + sha;
    }

    public @Nullable String file(ProviderReference work, @Nullable String sha, String path) {
        var base = repository(work);
        if (base == null
                || sha == null
                || !sha.matches("[0-9a-f]{40}|[0-9a-f]{64}")
                || !path.equals(EvidenceReader.plain(path))
                || path.contains("\\")
                || path.isBlank()) return null;
        for (String segment : path.split("/", -1))
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) return null;
        return base + "blob/" + sha + "/" + UriUtils.encodePath(path, StandardCharsets.UTF_8);
    }

    /** A milestone of the repository of the work. A milestone of a group has no address here. */
    public @Nullable String milestone(ProviderReference work, @Nullable String url) {
        var base = repository(work);
        return base != null
                        && url != null
                        && url.startsWith(base)
                        && url.substring(base.length()).matches("milestones?/[0-9]+")
                ? url
                : null;
    }

    public @Nullable String comment(Visible source, @Nullable String url) {
        if (source.url() == null || url == null || !url.startsWith(source.url() + "#")) return null;
        var anchor = url.substring(source.url().length() + 1);
        return manifest(source)
                        .filter(tool -> tool.addresses().isCommentAnchor(anchor))
                        .isPresent()
                ? url
                : null;
    }

    public @Nullable String pipeline(Visible work, @Nullable String path) {
        if (path == null
                || !path.startsWith("/")
                || manifest(work).filter(ScmManifest::supportsPipelines).isEmpty()) return null;
        String base = repository(work);
        return base == null ? null : check(work, URI.create(base).resolve(path).toString());
    }

    public @Nullable String check(ProviderReference source, @Nullable String url) {
        var base = repository(source);
        if (base == null
                || url == null
                || !url.startsWith(base)
                || ReviewedWorkUrls.page(url).isEmpty()) return null;
        return url.substring(base.length())
                        .matches("actions/runs/[0-9]+(/job/[0-9]+)?|runs/[0-9]+|jobs/[0-9]+|pipelines/[0-9]+")
                ? url
                : null;
    }
}
