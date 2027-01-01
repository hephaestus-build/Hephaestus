package de.tum.cit.aet.hephaestus.context.integrations.git.queries;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader.plain;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.access.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.access.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmLinks;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkChangesDTO;
import de.tum.cit.aet.hephaestus.context.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.RepositoryKey;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.eclipse.jgit.diff.DiffEntry;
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
import org.eclipse.jgit.treewalk.filter.TreeFilter;
import org.eclipse.jgit.util.io.DisabledOutputStream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewedDiff {
    private static final Pattern HEADER =
            Pattern.compile("(?m)^@@ -([0-9]+)(?:,([0-9]+))? [+]([0-9]+)(?:,([0-9]+))? @@");
    private final GitRepositoryManager git;
    private final ScmItemSourceAccess authors;
    private final GitCommitAuthors commitAuthors;
    private final RepositoryReadAccess access;
    private final ScmLinks links;

    /** One commit as Git holds it. Its author fields stay in the mirror: the tool's account names the author. */
    public record CommitLine(String sha, String title, Instant authoredAt) {}

    /**
     * What the mirror holds between the target and the head.
     *
     * @param commits the newest {@link #COMMITS} of the range, oldest first
     * @param totalCommits every commit of the range, or null beyond {@link #COUNTED_COMMITS}
     */
    public record Current(
            @Nullable WorkChangesDTO changes,
            List<CommitLine> commits,
            @Nullable Integer totalCommits) {}

    static final int COMMITS = 100;
    static final int COUNTED_COMMITS = 1000;

    /** Whether this server keeps mirrors at all. */
    public boolean isEnabled() {
        return git.isEnabled();
    }

    public @Nullable Current current(
            ItemRef item,
            long accountId,
            ProviderReference.Visible work,
            long repositoryId,
            @Nullable String target,
            String head) {
        var connection = item.connectionId();
        if (!git.isEnabled()
                || target == null
                || !ObjectId.isId(target)
                || !ObjectId.isId(head)
                || connection == null
                || !connection.toString().equals(work.origin().sourceKey())
                || !work.origin().provider().equals(item.sourceTool())
                || access.proof(
                                item.workspaceId(),
                                connection,
                                repositoryId,
                                accountId,
                                Set.of(Feature.CHANGES, Feature.FILES))
                        .isEmpty()
                || !authors.partlyWithheld(List.of(item), SourceReadAudience.PROCESSING)
                        .isEmpty()
                || !authors.partlyErased(List.of(item)).isEmpty()) return null;
        try {
            var key = new RepositoryKey(item.workspaceId(), repositoryId);
            Current current = git.read(key, repo -> {
                var from = ObjectId.fromString(target);
                var to = ObjectId.fromString(head);
                var base = RepositoryDiff.reviewBase(repo, from, to);
                if (base == null) return null;
                return commits(repo, base, to, files(repo, work, from, to, links));
            });
            // A push can move the head before the host updates the list of commits linked to the change.
            if (current == null
                    || !commitAuthors.readable(
                            key, current.commits().stream().map(CommitLine::sha).toList())) return null;
            return current;
        } catch (GitRepositoryManager.GitOperationException missing) {
            return null;
        }
    }

    static Current commits(Repository repo, ObjectId base, ObjectId head, @Nullable WorkChangesDTO changes)
            throws IOException {
        var shown = new ArrayList<RevCommit>();
        Integer total = 0;
        // No topological sort: it reads the whole range before the first commit, so no limit could stop it.
        try (var walk = new RevWalk(repo)) {
            walk.setRetainBody(false);
            walk.markStart(walk.parseCommit(head));
            walk.markUninteresting(walk.parseCommit(base));
            for (var commit = walk.next(); commit != null; commit = walk.next()) {
                if (total == COUNTED_COMMITS) {
                    total = null;
                    break;
                }
                total++;
                if (shown.size() < COMMITS) shown.add(commit);
            }
            var commits = new ArrayList<CommitLine>();
            for (var commit : shown.reversed()) {
                walk.parseBody(commit);
                commits.add(new CommitLine(
                        commit.name(),
                        plain(CommitMessages.withoutTrailerAddresses(commit.getShortMessage())),
                        commit.getAuthorIdent().getWhenAsInstant()));
            }
            return new Current(changes, commits, total);
        }
    }

    static @Nullable WorkChangesDTO files(
            Repository repo, ProviderReference work, ObjectId target, ObjectId head, ScmLinks links)
            throws IOException {
        var base = RepositoryDiff.reviewBase(repo, target, head);
        if (base == null) return null;
        var files = new ArrayList<WorkChangesDTO.WorkFileDTO>();
        int remaining = 240;
        int characters = 64000;
        int total = 0;
        try (var walk = new RevWalk(repo);
                var trees = new TreeWalk(repo)) {
            walk.setRetainBody(false);
            var before = walk.parseCommit(base);
            var after = walk.parseCommit(head);
            var renames = renames(repo, before, after);
            var renamed = Set.copyOf(renames.values());
            trees.addTree(before.getTree());
            trees.addTree(after.getTree());
            trees.setRecursive(true);
            trees.setFilter(TreeFilter.ANY_DIFF);
            while (trees.next()) {
                var path = trees.getPathString();
                boolean removed = trees.getFileMode(1).equals(FileMode.MISSING);
                if (removed && renamed.contains(path)) continue;
                total++;
                if (files.size() == 100) continue;
                if (path.length() > 1024 || !Arrays.equals(trees.getRawPath(), path.getBytes(StandardCharsets.UTF_8)))
                    return null;
                String previous = removed ? null : renames.get(path);
                if (previous != null && previous.length() > 1024) return null;
                String status = removed
                        ? "DELETED"
                        : previous != null
                                ? "RENAMED"
                                : trees.getFileMode(0).equals(FileMode.MISSING) ? "ADDED" : "MODIFIED";
                String url = links.file(work, removed ? base.name() : head.name(), path);
                var old = blob(repo, before, previous == null ? path : previous);
                var next = blob(repo, after, path);
                var change = patch(old, next);
                var shown = new ArrayList<EvidencePiece.Line>();
                var hunks = new ArrayList<WorkChangesDTO.WorkHunkDTO>();
                boolean partial = change == null;
                if (change != null) {
                    var headers = HEADER.matcher(change.text());
                    boolean found = headers.find();
                    while (found) {
                        int start = headers.start();
                        var hunkHeader = headers.toMatchResult();
                        found = headers.find();
                        String hunk = change.text()
                                .substring(
                                        start,
                                        found ? headers.start() : change.text().length());
                        if (hunk.length() > characters
                                || hunk.length() > 12000
                                || hunk.lines().count() > 80
                                || remaining == 0) {
                            partial = true;
                            break;
                        }
                        var lines = lines(plain(hunk), url, removed ? CitationSide.OLD : CitationSide.NEW);
                        if (lines.isEmpty() || lines.size() > remaining) {
                            partial = true;
                            break;
                        }
                        shown.addAll(lines);
                        hunks.add(new WorkChangesDTO.WorkHunkDTO(
                                hunkHeader.group(),
                                Integer.parseInt(hunkHeader.group(1)),
                                hunkHeader.group(2) == null ? 1 : Integer.parseInt(hunkHeader.group(2)),
                                Integer.parseInt(hunkHeader.group(3)),
                                hunkHeader.group(4) == null ? 1 : Integer.parseInt(hunkHeader.group(4)),
                                lines.size()));
                        remaining -= lines.size();
                        characters -= hunk.length();
                    }
                }
                files.add(new WorkChangesDTO.WorkFileDTO(
                        plain(path),
                        status,
                        change == null ? null : change.additions(),
                        change == null ? null : change.deletions(),
                        url,
                        shown,
                        partial,
                        previous == null ? null : plain(previous),
                        (old == null || next == null) ? null : (RawText.isBinary(old) || RawText.isBinary(next)),
                        hunks));
            }
        }
        return new WorkChangesDTO(base.name(), head.name(), files, total > files.size(), total);
    }

    /** The new path of each file that Git reads as a rename, with its path before. */
    private static Map<String, String> renames(Repository repo, RevCommit before, RevCommit after) throws IOException {
        var renames = new HashMap<String, String>();
        try (var formatter = new DiffFormatter(DisabledOutputStream.INSTANCE)) {
            formatter.setRepository(repo);
            formatter.setDetectRenames(true);
            for (var entry : formatter.scan(before.getTree(), after.getTree()))
                if (entry.getChangeType() == DiffEntry.ChangeType.RENAME)
                    renames.put(entry.getNewPath(), entry.getOldPath());
        }
        return renames;
    }

    public record Location(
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

    public EvidencePiece open(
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
                || !request.currentSources().contains(PullRequestContentSource.DIFF)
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
            var url = links.file(source, location.revision(), location.path());
            var numbered = hunk == null ? List.<EvidencePiece.Line>of() : lines(hunk, url, location.side());
            if (hunk != null && !numbered.isEmpty())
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
                        location.suggestion(),
                        numbered,
                        null,
                        url == null ? null : url + "#L" + location.first());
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

    static List<EvidencePiece.Line> lines(String hunk, @Nullable String url, CitationSide side) {
        var header = HEADER.matcher(hunk);
        if (!header.lookingAt()) return List.of();
        int old = Integer.parseInt(header.group(1)), next = Integer.parseInt(header.group(3));
        int oldEnd = old + (header.group(2) == null ? 1 : Integer.parseInt(header.group(2)));
        int nextEnd = next + (header.group(4) == null ? 1 : Integer.parseInt(header.group(4)));
        var result = new ArrayList<EvidencePiece.Line>();
        for (String line : hunk.substring(header.end()).split("\n", -1)) {
            if (line.isEmpty() || line.startsWith("\\")) continue;
            var text = line.substring(1);
            var anchor = url == null ? null : url + "#L" + (side == CitationSide.NEW ? next : old);
            switch (line.charAt(0)) {
                case ' ' -> result.add(new EvidencePiece.Line(old++, next++, text, anchor));
                case '+' ->
                    result.add(new EvidencePiece.Line(null, next++, text, side == CitationSide.NEW ? anchor : null));
                case '-' ->
                    result.add(new EvidencePiece.Line(old++, null, text, side == CitationSide.OLD ? anchor : null));
                default -> {
                    return List.of();
                }
            }
        }
        return old == oldEnd && next == nextEnd ? List.copyOf(result) : List.of();
    }

    private record Patch(int additions, int deletions, String text) {}

    private static @Nullable Patch patch(byte @Nullable [] before, byte @Nullable [] after) throws IOException {
        if (before == null || after == null || RawText.isBinary(before) || RawText.isBinary(after)) return null;
        var oldText = new RawText(before);
        var newText = new RawText(after);
        if (oldText.size() > 4096 || newText.size() > 4096) return null;
        var edits = new HistogramDiff().diff(RawTextComparator.DEFAULT, oldText, newText);
        var output = new ByteArrayOutputStream();
        try (var formatter = new DiffFormatter(output)) {
            formatter.setContext(5);
            formatter.format(edits, oldText, newText);
        }
        String patch;
        try {
            patch = StandardCharsets.UTF_8
                    .newDecoder()
                    .decode(ByteBuffer.wrap(output.toByteArray()))
                    .toString();
        } catch (CharacterCodingException invalid) {
            return null;
        }
        int additions = 0, deletions = 0;
        for (var edit : edits) {
            additions += edit.getLengthB();
            deletions += edit.getLengthA();
        }
        return new Patch(additions, deletions, patch);
    }

    static @Nullable String hunk(
            byte @Nullable [] before, byte @Nullable [] after, EvidenceReader.Citation citation, Location location)
            throws IOException {
        var change = patch(before, after);
        if (change == null || before == null || after == null) return null;
        var patch = change.text();
        boolean old = location.side() == CitationSide.OLD;
        if (location.comment() == null
                && !citation.matches(StandardCharsets.UTF_8
                        .newDecoder()
                        .decode(ByteBuffer.wrap(old ? before : after))
                        .toString())) return null;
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
