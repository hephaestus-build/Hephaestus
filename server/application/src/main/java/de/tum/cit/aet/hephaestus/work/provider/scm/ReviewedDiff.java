package de.tum.cit.aet.hephaestus.work.provider.scm;

import static de.tum.cit.aet.hephaestus.work.spi.EvidenceReader.plain;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceFingerprint;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.eclipse.jgit.diff.DiffFormatter;
import org.eclipse.jgit.diff.HistogramDiff;
import org.eclipse.jgit.diff.RawText;
import org.eclipse.jgit.diff.RawTextComparator;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ReviewedDiff {
    private static final Pattern HEADER =
            Pattern.compile("(?m)^@@ -([0-9]+)(?:,([0-9]+))? [+]([0-9]+)(?:,([0-9]+))? @@");
    private final GitRepositoryManager git;

    record Location(
            String path,
            CitationSide side,
            int first,
            int last,
            EvidencePiece.@Nullable Turn comment,
            @Nullable String suggestion,
            @Nullable String revision) {
        boolean matches(String base, String head) {
            return (side == CitationSide.OLD ? base : head).equals(revision);
        }
    }

    EvidencePiece open(
            RepositoryKey key,
            ProviderReference source,
            EvidenceReader.Request request,
            EvidenceReader.Citation citation,
            Location location) {
        var fields = request.version().split(":", -1);
        var pair = fields.length < 3 || fields[2].isBlank()
                ? null
                : ScmVersion.parse(new ItemVersion(request.version(), fields[2]))
                        .orElse(null);
        if (pair == null
                || !ObjectId.isId(pair.base())
                || !ObjectId.isId(pair.head())
                || !SourceFingerprint.git(PullRequestContentSource.DIFF, pair.base() + ":" + pair.head())
                        .equals(request.fingerprints().get(PullRequestContentSource.DIFF))
                || location.first() < 1
                || location.last() < location.first()
                || location.path().length() > 1024
                || !git.isEnabled()) return citation.quoteOnly();
        try {
            String hunk = git.read(key, repo -> {
                try (var walk = new RevWalk(repo)) {
                    walk.setRetainBody(false);
                    var head = walk.parseCommit(ObjectId.fromString(pair.head()));
                    var base = commonBase(walk, walk.parseCommit(ObjectId.fromString(pair.base())), head);
                    if (base == null || !location.matches(base.name(), head.name())) return null;
                    return hunk(
                            blob(repo, base, location.path()), blob(repo, head, location.path()), citation, location);
                }
            });
            if (hunk != null)
                return new EvidencePiece.Diff(
                        "DIFF",
                        source,
                        request.version(),
                        request.observedAt(),
                        List.of("Only the hunk around this line appears here."),
                        plain(location.path()),
                        hunk,
                        location.side(),
                        location.first(),
                        location.last(),
                        location.comment(),
                        location.suggestion());
        } catch (GitRepositoryManager.GitOperationException missing) {
            // The mirror can be on another server or its objects can have expired.
        }
        return citation.quoteOnly();
    }

    /** On linear paths the first common commit is the review base. Leave merges and longer walks unproved. */
    private static @Nullable RevCommit commonBase(RevWalk walk, RevCommit targetTip, RevCommit headTip)
            throws IOException {
        var target = targetTip;
        var head = headTip;
        Set<ObjectId> left = new HashSet<>(), right = new HashSet<>();
        for (int i = 0; i < 256; i++) {
            left.add(target);
            right.add(head);
            if (right.contains(target)) return target;
            if (left.contains(head)) return head;
            if (target.getParentCount() == 1) target = walk.parseCommit(target.getParent(0));
            if (head.getParentCount() == 1) head = walk.parseCommit(head.getParent(0));
        }
        return null;
    }

    private static byte @Nullable [] blob(Repository repo, RevCommit commit, String path) throws IOException {
        try (var file = TreeWalk.forPath(repo, path, commit.getTree())) {
            if (file == null) return new byte[0];
            var mode = file.getFileMode(0);
            if (!mode.equals(FileMode.REGULAR_FILE) && !mode.equals(FileMode.EXECUTABLE_FILE)) return null;
            var blob = repo.open(file.getObjectId(0), Constants.OBJ_BLOB);
            return blob.getSize() > 131072 ? null : blob.getBytes(131072);
        }
    }

    static @Nullable String hunk(
            byte @Nullable [] before, byte @Nullable [] after, EvidenceReader.Citation citation, Location location)
            throws IOException {
        if (before == null || after == null || RawText.isBinary(before) || RawText.isBinary(after)) return null;
        var oldText = new RawText(before);
        var newText = new RawText(after);
        if (oldText.size() > 4096 || newText.size() > 4096) return null;
        boolean old = location.side() == CitationSide.OLD;
        if (location.comment() == null
                && !citation.matches(StandardCharsets.UTF_8
                        .newDecoder()
                        .decode(ByteBuffer.wrap(old ? before : after))
                        .toString())) return null;
        var edits = new HistogramDiff().diff(RawTextComparator.DEFAULT, oldText, newText);
        var output = new ByteArrayOutputStream();
        try (var formatter = new DiffFormatter(output)) {
            formatter.format(edits, oldText, newText);
        }
        String patch = StandardCharsets.UTF_8
                .newDecoder()
                .decode(ByteBuffer.wrap(output.toByteArray()))
                .toString();
        var headers = HEADER.matcher(patch);
        while (headers.find()) {
            String count = headers.group(old ? 2 : 4);
            int start = Integer.parseInt(headers.group(old ? 1 : 3));
            if (location.first() < start || location.last() >= start + (count == null ? 1 : Integer.parseInt(count)))
                continue;
            int offset = headers.start();
            String part = patch.substring(offset, headers.find() ? headers.start() : patch.length());
            if (part.length() > 12000 || part.lines().count() > 80) return null;
            var shown = plain(part);
            return shown.length() > 12000 ? null : shown;
        }
        return null;
    }
}
