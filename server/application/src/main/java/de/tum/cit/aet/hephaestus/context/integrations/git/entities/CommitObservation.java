package de.tum.cit.aet.hephaestus.context.integrations.git.entities;

import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** One commit as seen by a provider or read from Git. The caller owns the transaction and related writes. */
@NamedInterface("spi")
public record CommitObservation(
        Long repositoryId,
        String sha,
        @Nullable String message,
        @Nullable String messageBody,
        @Nullable Instant authoredAt,
        @Nullable Instant committedAt,
        Actor author,
        Actor committer) {

    @NamedInterface("spi")
    public record Actor(
            @Nullable Long userId,
            @Nullable String email,
            @Nullable String name) {
        public Actor(@Nullable Long userId, @Nullable String email) {
            this(userId, email, null);
        }
    }

    private enum Source {
        PROVIDER,
        STORED_EMAIL,
        GIT
    }

    /**
     * A push has no line counts and one timestamp for both dates, and its file list can be missing or cut. So it only
     * fills what a sync or a Git capture has not stored.
     */
    public void storePush(CommitRepository commits, boolean asFallback, @Nullable Integer changedFiles) {
        commits.upsertPushedCommit(this, asFallback || changedFiles == null ? 0 : changedFiles, Instant.now());
    }

    public void storeProviderCommit(
            CommitRepository commits,
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable Integer changedFiles) {
        store(commits, Source.PROVIDER, additions, deletions, changedFiles);
    }

    /** A commit list with email addresses alone can fill missing links but cannot replace an existing link. */
    public void storeEmailResolvedCommit(CommitRepository commits) {
        store(commits, Source.STORED_EMAIL, null, null, null);
    }

    public void storeGitCapture(CommitRepository commits, int additions, int deletions, int changedFiles) {
        store(commits, Source.GIT, additions, deletions, changedFiles);
    }

    private void store(
            CommitRepository commits,
            Source source,
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable Integer changedFiles) {
        commits.upsertCommit(
                this,
                additions,
                deletions,
                changedFiles,
                Instant.now(),
                source == Source.GIT,
                source != Source.PROVIDER);
    }
}
