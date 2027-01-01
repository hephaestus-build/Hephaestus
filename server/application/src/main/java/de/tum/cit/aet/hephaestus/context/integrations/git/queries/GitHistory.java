package de.tum.cit.aet.hephaestus.context.integrations.git.queries;

import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git.CommitMessages;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git.GitCommitAuthors;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryManager.GitOperationException;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Reads the clone under its lock. The host checks repository and item access. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitHistory {
    private final GitRepositoryManager mirrors;
    private final GitCommitAuthors authors;

    public record Entry(String sha, String headline, Instant authoredAt, List<String> parentShas) {}

    /** Only a complete history can rule out a fast-forward. A missing branch or object is unknown. */
    public @Nullable Boolean reachable(RepositoryKey repository, String headSha, String targetBranch) {
        String branch = Constants.R_HEADS + targetBranch;
        if (!Repository.isValidRefName(branch) || !ObjectId.isId(headSha)) return null;
        return read(repository, repo -> {
            var target = repo.exactRef(branch);
            if (target == null || target.getObjectId() == null) return null;
            try (var walk = new RevWalk(repo)) {
                walk.setRetainBody(false);
                return walk.isMergedInto(
                        walk.parseCommit(ObjectId.fromString(headSha)), walk.parseCommit(target.getObjectId()));
            }
        });
    }

    /** Reads one commit without calculating a diff or visiting its ancestors. */
    public @Nullable Entry commit(RepositoryKey repository, String sha) {
        if (!ObjectId.isId(sha) || !authors.readable(repository, List.of(sha))) return null;
        return read(repository, repo -> {
            try (var walk = new RevWalk(repo)) {
                return entry(walk.parseCommit(ObjectId.fromString(sha)));
            }
        });
    }

    /** All non-merge commits of the pinned range, or no answer if the list would be incomplete. */
    public @Nullable List<Entry> nonMergeCommits(RepositoryKey repository, String baseSha, String headSha, int limit) {
        if (limit < 0 || !ObjectId.isId(baseSha) || !ObjectId.isId(headSha)) return null;
        List<Entry> result = read(repository, repo -> {
            try (var walk = new RevWalk(repo)) {
                walk.setRetainBody(false);
                walk.markStart(walk.parseCommit(ObjectId.fromString(headSha)));
                walk.markUninteresting(walk.parseCommit(ObjectId.fromString(baseSha)));
                var entries = new ArrayList<Entry>();
                for (RevCommit commit = walk.next(); commit != null; commit = walk.next()) {
                    if (Thread.currentThread().isInterrupted()) return null;
                    if (commit.getParentCount() > 1) continue;
                    if (entries.size() == limit) return null;
                    walk.parseBody(commit);
                    var item = entry(commit);
                    commit.disposeBody();
                    if (item == null) return null;
                    entries.add(item);
                }
                return List.copyOf(entries);
            }
        });
        if (result == null
                || !authors.readable(repository, result.stream().map(Entry::sha).toList())) return null;
        return result;
    }

    private static @Nullable Entry entry(RevCommit commit) {
        var author = commit.getAuthorIdent();
        if (author == null) return null;
        return new Entry(
                commit.name(),
                CommitMessages.withoutTrailerAddresses(
                        commit.getFullMessage().lines().findFirst().orElse("")),
                author.getWhenAsInstant(),
                Arrays.stream(commit.getParents()).map(ObjectId::name).toList());
    }

    private <T> @Nullable T read(RepositoryKey repository, GitRepositoryManager.MirrorRead<T> query) {
        if (!mirrors.isRepositoryCloned(repository)) return null;
        try {
            return mirrors.read(
                    repository,
                    repo -> repo.getObjectDatabase().getShallowCommits().isEmpty() ? query.apply(repo) : null);
        } catch (GitOperationException unavailable) {
            return null;
        }
    }
}
