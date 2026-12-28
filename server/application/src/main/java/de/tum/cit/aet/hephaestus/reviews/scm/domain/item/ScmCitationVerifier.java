package de.tum.cit.aet.hephaestus.reviews.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.admission.AuthoredEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationToCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerifier;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import org.eclipse.jgit.patch.FileHeader;
import org.eclipse.jgit.patch.Patch;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Checks SCM reference semantics against the pinned item and captured range, never live work. */
@Component
@ConditionalOnServerRole
public class ScmCitationVerifier implements CitationVerifier {
    /** A string inside one check run of a record: the record path, then the run's index. */
    private static final String REVIEW_THREADS = "context/review_threads.json";

    private final ObjectMapper mapper;

    public ScmCitationVerifier(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Set<ItemKind> kinds() {
        return Set.of(
                ScmItemEvents.ISSUE,
                ScmItemEvents.PULL_REQUEST,
                ScmItemEvents.PULL_REQUEST_REVIEW,
                ScmItemEvents.REPOSITORY,
                ScmItemEvents.FILE);
    }

    @Override
    public @Nullable SourceKind changeSource(ItemKind item) {
        return ScmItemEvents.CHANGES.contains(item) ? PullRequestContentSource.DIFF : null;
    }

    @Override
    public @Nullable String writer(EvidenceCitation citation, int offset, Function<String, @Nullable String> record) {
        return AuthoredEvidence.field(author(citation, offset, record), "authorId", "author_id", "author");
    }

    @Override
    public @Nullable String writerLabel(
            EvidenceCitation citation, int offset, Function<String, @Nullable String> record) {
        return AuthoredEvidence.field(author(citation, offset, record), "authorName", "authorLogin", "author");
    }

    private @Nullable JsonNode author(
            EvidenceCitation citation, int offset, Function<String, @Nullable String> record) {
        String path = citation.sourcePath();
        String entries = switch (path) {
            case REVIEW_THREADS -> "/reviewDecisions/\\d+";
            case "context/comments.json" -> "/\\d+";
            case "context/general_comments.json" -> "/comments/\\d+";
            default -> null;
        };
        if (entries == null) return null;
        String body = record.apply(path);
        return body == null ? null : AuthoredEvidence.writer(mapper, body, path, entries, citation, offset);
    }

    @Override
    public boolean hasChangedLine(CitationCheck check) {
        if (!ScmItemEvents.CHANGES.contains(check.item().kind())) return false;
        Path root = check.evidence().source();
        Path path = root.resolve(PullRequestContentSource.CHANGE_FILE).normalize();
        try {
            if (!path.startsWith(root)
                    || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                    || Files.size(path) > 64L * 1024 * 1024
                    || !path.toRealPath().startsWith(root.toRealPath())) return false;
            var change = mapper.readTree(Files.readAllBytes(path));
            // The provider's target tip can be ahead of the merge base used to capture this diff.
            var base = change.path("base_sha").asString(null);
            var head = change.path("head_sha").asString(null);
            var patch = new Patch();
            byte[] bytes = change.path("diff").asString("").getBytes(StandardCharsets.UTF_8);
            patch.parse(bytes, 0, bytes.length);
            return patch.getErrors().isEmpty()
                    && check.citations().stream()
                            .anyMatch(c -> basisCommit(c, c.side(), c.side() == CitationSide.OLD ? base : head)
                                    && intersectsChange(patch.getFiles(), c, c.side()));
        } catch (IOException | RuntimeException failed) {
            return false;
        }
    }

    private static boolean intersectsChange(
            List<? extends FileHeader> files, CitationToCheck citation, CitationSide side) {
        for (var file : files) {
            if (!citation.path().equals(side == CitationSide.NEW ? file.getNewPath() : file.getOldPath())) continue;
            for (var edit : file.toEditList()) {
                int first = side == CitationSide.NEW ? edit.getBeginB() : edit.getBeginA();
                int end = side == CitationSide.NEW ? edit.getEndB() : edit.getEndA();
                if (first < end && citation.startLine() <= end && citation.endLine() > first) return true;
            }
        }
        return false;
    }

    private static boolean basisCommit(CitationToCheck citation, CitationSide expectedSide, @Nullable String commit) {
        if (commit == null) return false;
        if (citation.source().equals(PullRequestContentSource.DIFF.value()))
            return citation.side() == expectedSide && (citation.commit() == null || commit.equals(citation.commit()));
        return commit.equals(citation.commit());
    }
}
