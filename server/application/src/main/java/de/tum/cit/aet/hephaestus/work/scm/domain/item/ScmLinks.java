package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.work.scm.domain.workurl.ReviewedWorkUrls;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.Nullable;
import org.springframework.web.util.UriUtils;

public final class ScmLinks {
    private ScmLinks() {}

    private static @Nullable String repository(ProviderReference source) {
        if (!(source instanceof Visible work)
                || !(work.place() instanceof ProviderReference.VisiblePlace repo)
                || repo.url() == null
                || !repo.origin().equals(work.origin())) return null;
        return switch (work.origin().provider()) {
            case "GITHUB" -> repo.url() + "/";
            case "GITLAB" -> repo.url() + "/-/";
            default -> null;
        };
    }

    public static @Nullable String commit(ProviderReference work, @Nullable String sha) {
        var base = repository(work);
        return base == null || sha == null || !sha.matches("[0-9a-f]{40}|[0-9a-f]{64}") ? null : base + "commit/" + sha;
    }

    public static @Nullable String file(ProviderReference work, @Nullable String sha, String path) {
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

    public static @Nullable String comment(Visible source, @Nullable String url) {
        if (source.url() == null || url == null || !url.startsWith(source.url() + "#")) return null;
        var anchor = url.substring(source.url().length() + 1);
        return switch (source.origin().provider()) {
            case "GITHUB" -> anchor.matches("(issuecomment-|discussion_r|pullrequestreview-)[1-9][0-9]*") ? url : null;
            case "GITLAB" -> anchor.matches("note_[1-9][0-9]*") ? url : null;
            default -> null;
        };
    }

    public static @Nullable String pipeline(Visible work, @Nullable String path) {
        if (!"GITLAB".equals(work.origin().provider()) || path == null || !path.startsWith("/")) return null;
        String base = repository(work);
        return base == null
                ? null
                : check(work, java.net.URI.create(base).resolve(path).toString());
    }

    public static @Nullable String check(ProviderReference source, @Nullable String url) {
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
