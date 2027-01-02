package de.tum.cit.aet.hephaestus.context.integrations.git.queries;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.GitOperationException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.RepositoryDiff;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.Serial;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.eclipse.jgit.diff.DiffEntry;
import org.eclipse.jgit.diff.DiffFormatter;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.patch.FileHeader;
import org.eclipse.jgit.revwalk.RevTree;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.EmptyTreeIterator;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.treewalk.filter.TreeFilter;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Reads a pair of pinned trees. The caller proves the grant and the membership of the range in the change. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitDiff {
    private static final int MAX_FILES = 5000;
    private static final int MAX_PATCH_BYTES = 1024 * 1024;
    private static final int MAX_INPUT_BYTES = 32 * MAX_PATCH_BYTES;
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final GitRepositoryManager mirrors;

    public sealed interface Result permits Changes, Gap {}

    public enum Gap implements Result {
        UNAVAILABLE,
        TOO_LARGE
    }

    /** The entries keep object IDs, not file content. Reuse them while searching a verified change. */
    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class Changes implements Result {
        private final RepositoryKey key;
        private final boolean merge;
        private final List<File> files;
        private final Map<String, DiffEntry> entries;

        public boolean merge() {
            return merge;
        }

        public List<File> files() {
            return files;
        }
    }

    public record File(
            String path,
            @Nullable String previousPath,
            String status,
            int additions,
            int deletions,
            boolean binary,
            @Nullable String patch) {}

    /** A null base denotes the empty tree before a root. A null path lists files without patches. */
    public Result read(RepositoryKey key, @Nullable String from, String to, @Nullable String path) {
        if ((from != null && !ObjectId.isId(from))
                || !ObjectId.isId(to)
                || (path != null && path.isBlank())
                || !mirrors.isRepositoryCloned(key)) return Gap.UNAVAILABLE;
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        return visit(key, repo -> read(key, repo, from, to, path, deadline));
    }

    private Result visit(RepositoryKey key, GitRepositoryManager.MirrorRead<Result> read) {
        try {
            var result = mirrors.read(key, read);
            return result == null ? Gap.UNAVAILABLE : result;
        } catch (TooLarge | CancellationException limit) {
            return Gap.TOO_LARGE;
        } catch (GitOperationException missing) {
            return Gap.UNAVAILABLE;
        }
    }

    private static Result read(
            RepositoryKey key, Repository repo, @Nullable String from, String to, @Nullable String path, long deadline)
            throws IOException {
        var out = new PatchBuffer();
        try (var walk = new RevWalk(repo);
                var formatter = RepositoryDiff.formatter(repo, out)) {
            checkTime(deadline);
            walk.setRetainBody(false);
            var head = walk.parseCommit(ObjectId.fromString(to));
            if (from == null
                    && (head.getParentCount() != 0
                            || walk.getObjectReader().getShallowCommits().contains(head))) return Gap.UNAVAILABLE;
            var base = from == null
                    ? null
                    : walk.parseCommit(ObjectId.fromString(from)).getTree();
            if (!fits(repo, base, head.getTree(), deadline)) return Gap.TOO_LARGE;
            var entries = formatter.scan(base, head.getTree());
            checkTime(deadline);
            if (entries.size() > MAX_FILES) return Gap.TOO_LARGE;
            var files = new ArrayList<File>();
            var paths = new LinkedHashMap<String, DiffEntry>();
            for (var entry : entries) {
                String name =
                        entry.getChangeType() == DiffEntry.ChangeType.DELETE ? entry.getOldPath() : entry.getNewPath();
                if (name.isBlank() || paths.put(name, entry) != null) return Gap.UNAVAILABLE;
                if (path != null && !path.equals(name)) continue;
                checkTime(deadline);
                var file = describe(formatter, out, entry, name, path != null);
                if (file == null) return Gap.UNAVAILABLE;
                files.add(file);
            }
            checkTime(deadline);
            if (path != null && files.isEmpty()) return Gap.UNAVAILABLE;
            return new Changes(key, head.getParentCount() > 1, List.copyOf(files), paths);
        }
    }

    /** Format a file in a previously bounded inventory without scanning both trees again for every search hit. */
    Result open(Changes changes, String name) {
        var entry = changes.entries.get(name);
        if (entry == null) return Gap.UNAVAILABLE;
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        return visit(changes.key, repo -> {
            checkTime(deadline);
            var out = new PatchBuffer();
            try (var formatter = RepositoryDiff.formatter(repo, out)) {
                var file = describe(formatter, out, entry, name, true);
                checkTime(deadline);
                return file == null
                        ? Gap.UNAVAILABLE
                        : new Changes(changes.key, changes.merge, List.of(file), Map.of(name, entry));
            }
        });
    }

    private static @Nullable File describe(
            DiffFormatter formatter, PatchBuffer out, DiffEntry entry, String name, boolean includePatch)
            throws IOException {
        var header = formatter.toFileHeader(entry);
        var file = RepositoryDiff.fileChange(entry, header);
        boolean binary = header.getPatchType() != FileHeader.PatchType.UNIFIED;
        String patch = null;
        if (includePatch && !binary) {
            formatter.format(entry);
            formatter.flush();
            patch = RepositoryDiff.patchText(out);
            if (patch == null) return null;
        }
        return new File(
                name,
                file.previousFilename(),
                entry.getChangeType().name(),
                file.additions(),
                file.deletions(),
                binary,
                patch);
    }

    /** Bound both sides before JGit collects every entry and compares blobs to detect renames. */
    private static boolean fits(Repository repo, @Nullable RevTree before, RevTree after, long deadline)
            throws IOException {
        try (var trees = new TreeWalk(repo)) {
            if (before == null) trees.addTree(new EmptyTreeIterator());
            else trees.addTree(before);
            trees.addTree(after);
            trees.setRecursive(true);
            trees.setFilter(TreeFilter.ANY_DIFF);
            int entries = 0;
            long bytes = MAX_INPUT_BYTES;
            while (trees.next()) {
                checkTime(deadline);
                if (++entries > 2 * MAX_FILES || trees.getPathLength() > 4096) return false;
                if (!Arrays.equals(trees.getRawPath(), trees.getPathString().getBytes(StandardCharsets.UTF_8)))
                    throw new IOException("Cannot represent Git path");
                for (int side = 0; side < 2; side++) {
                    if (trees.getFileMode(side).getObjectType() != Constants.OBJ_BLOB) continue;
                    long size = trees.getObjectReader().getObjectSize(trees.getObjectId(side), Constants.OBJ_BLOB);
                    bytes -= size;
                    if (bytes < 0) return false;
                }
            }
            return true;
        }
    }

    private static void checkTime(long deadline) {
        if (Thread.currentThread().isInterrupted() || System.nanoTime() - deadline >= 0) throw new TooLarge();
    }

    private static final class TooLarge extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;
    }

    private static final class PatchBuffer extends ByteArrayOutputStream {
        @Override
        public synchronized void write(int value) {
            if (size() >= MAX_PATCH_BYTES) throw new TooLarge();
            super.write(value);
        }

        @Override
        public synchronized void write(byte[] data, int offset, int length) {
            if (length > MAX_PATCH_BYTES - size()) throw new TooLarge();
            super.write(data, offset, length);
        }
    }
}
