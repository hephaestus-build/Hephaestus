package de.tum.cit.aet.hephaestus.context.integrations.git.sync;

import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitDetails.FileChange;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitFileChange.ChangeType;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.eclipse.jgit.diff.DiffAlgorithm;
import org.eclipse.jgit.diff.DiffEntry;
import org.eclipse.jgit.diff.DiffFormatter;
import org.eclipse.jgit.diff.Edit;
import org.eclipse.jgit.diff.RawTextComparator;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.patch.FileHeader;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.revwalk.filter.RevFilter;
import org.eclipse.jgit.treewalk.CanonicalTreeParser;
import org.eclipse.jgit.util.io.DisabledOutputStream;
import org.jspecify.annotations.Nullable;

/**
 * Reads the review base, changed paths and diff from Git for planning and citation verification.
 * Rename detection matches {@code git diff -M50%} used by the container.
 */
public final class RepositoryDiff {

    /** {@code git diff -M50%}. */
    private static final int RENAME_SCORE = 50;

    private RepositoryDiff() {}

    /**
     * The merge base of the reviewed head and the target. For a merge that integrated this head,
     * use the target at the merge's first parent. A head that is the target itself changes nothing.
     * Null when the histories are disjoint, or when the target went past the head and no merge has the
     * head as its second parent: the change is then unknown, not empty.
     */
    public static @Nullable ObjectId reviewBase(Repository repo, ObjectId target, ObjectId head) throws IOException {
        if (target.equals(head)) return head;
        ObjectId compared = target;
        try (RevWalk walk = new RevWalk(repo)) {
            walk.setRetainBody(false);
            walk.markStart(walk.parseCommit(target));
            walk.markUninteresting(walk.parseCommit(head));
            for (RevCommit commit = walk.next(); commit != null; commit = walk.next()) {
                RevCommit[] parents = commit.getParents();
                if (parents.length >= 2 && parents[1].getId().equals(head)) {
                    compared = parents[0].getId();
                    break;
                }
            }
        }
        try (RevWalk walk = new RevWalk(repo)) {
            walk.setRevFilter(RevFilter.MERGE_BASE);
            walk.markStart(walk.parseCommit(compared));
            walk.markStart(walk.parseCommit(head));
            RevCommit base = walk.next();
            return base == null || base.getId().equals(head) ? null : base.getId();
        }
    }

    /** Every path the change touches, under its old name and its new one. */
    public static Set<String> changedPaths(Repository repo, ObjectId base, ObjectId head) throws IOException {
        Set<String> paths = new TreeSet<>();
        try (DiffFormatter formatter = formatter(repo, DisabledOutputStream.INSTANCE)) {
            for (DiffEntry entry : entries(repo, formatter, base, head)) {
                if (entry.getChangeType() != DiffEntry.ChangeType.ADD) paths.add(entry.getOldPath());
                if (entry.getChangeType() != DiffEntry.ChangeType.DELETE) paths.add(entry.getNewPath());
            }
        }
        return Set.copyOf(paths);
    }

    /**
     * The change as {@code git diff -M50%} prints it, for a literal search. A review that captured no checkout reads its
     * change view from it ({@code writeCapturedChangeView} in {@code pi-change.ts}); one with a checkout derives the view
     * there with Git.
     */
    public static String unifiedDiff(Repository repo, ObjectId base, ObjectId head) throws IOException {
        var out = new ByteArrayOutputStream();
        try (DiffFormatter formatter = formatter(repo, out)) {
            formatter.format(entries(repo, formatter, base, head));
            formatter.flush();
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    public static List<DiffEntry> files(Repository repo, ObjectId base, ObjectId head) throws IOException {
        try (DiffFormatter formatter = formatter(repo, DisabledOutputStream.INSTANCE)) {
            return entries(repo, formatter, base, head);
        }
    }

    /** Format only the requested file. A binary marker or a lossy decode cannot prove a textual change. */
    public static @Nullable String patch(Repository repo, DiffEntry entry) throws IOException {
        var out = new ByteArrayOutputStream();
        try (DiffFormatter formatter = formatter(repo, out)) {
            formatter.format(entry);
            formatter.flush();
        }
        return patchText(out);
    }

    public static @Nullable String patchText(ByteArrayOutputStream out) {
        var text = out.toString(StandardCharsets.UTF_8);
        if (text.indexOf('\uFFFD') >= 0 || text.contains("\nBinary files ")) return null;
        int hunk = text.indexOf("\n@@ ");
        return hunk < 0 ? text : text.substring(hunk + 1);
    }

    private static List<DiffEntry> entries(Repository repo, DiffFormatter formatter, ObjectId base, ObjectId head)
            throws IOException {
        try (ObjectReader reader = repo.newObjectReader();
                RevWalk walk = new RevWalk(repo)) {
            return formatter.scan(tree(reader, walk, base), tree(reader, walk, head));
        }
    }

    public static FileChange fileChange(DiffEntry entry, FileHeader header) {
        int added = 0;
        int deleted = 0;
        for (Edit edit : header.toEditList()) {
            deleted += edit.getEndA() - edit.getBeginA();
            added += edit.getEndB() - edit.getBeginB();
        }
        boolean renamedOrCopied = entry.getChangeType() == DiffEntry.ChangeType.RENAME
                || entry.getChangeType() == DiffEntry.ChangeType.COPY;
        return new FileChange(
                entry.getChangeType() == DiffEntry.ChangeType.DELETE ? entry.getOldPath() : entry.getNewPath(),
                switch (entry.getChangeType()) {
                    case ADD -> ChangeType.ADDED;
                    case MODIFY -> ChangeType.MODIFIED;
                    case DELETE -> ChangeType.REMOVED;
                    case RENAME -> ChangeType.RENAMED;
                    case COPY -> ChangeType.COPIED;
                },
                added,
                deleted,
                Math.addExact(added, deleted),
                renamedOrCopied ? entry.getOldPath() : null);
    }

    public static DiffFormatter formatter(Repository repo, OutputStream out) {
        DiffFormatter formatter = new DiffFormatter(out);
        formatter.setRepository(repo);
        formatter.setDiffAlgorithm(DiffAlgorithm.getAlgorithm(DiffAlgorithm.SupportedAlgorithm.HISTOGRAM));
        formatter.setDiffComparator(RawTextComparator.DEFAULT);
        formatter.setDetectRenames(true);
        formatter.getRenameDetector().setRenameScore(RENAME_SCORE);
        return formatter;
    }

    private static CanonicalTreeParser tree(ObjectReader reader, RevWalk walk, ObjectId commit) throws IOException {
        var parser = new CanonicalTreeParser();
        parser.reset(reader, walk.parseCommit(commit).getTree());
        return parser;
    }
}
