package de.tum.cit.aet.hephaestus.integration.scm.domain.commit;

import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** One commit as seen by a provider or read from Git. The caller owns the transaction and related writes. */
@NamedInterface("spi")
public record CommitObservation(
        Long repositoryId,
        String sha,
        @Nullable String message,
        @Nullable String messageBody,
        @Nullable String htmlUrl,
        @Nullable Instant authoredAt,
        @Nullable Instant committedAt,
        Actor author,
        Actor committer) {

    public record Actor(@Nullable Long userId, @Nullable String email) {}

    private enum Source {
        PROVIDER,
        STORED_EMAIL,
        GIT
    }

    /** A fallback supplies no statistics. A regular push can report a file count but has no line counts. */
    public void storePush(CommitRepository commits, boolean asFallback, @Nullable Integer changedFiles) {
        if (asFallback) {
            storeProviderCommit(commits, null, null, null);
        } else {
            storeProviderCommit(commits, 0, 0, changedFiles);
        }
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

    void storeGitCapture(CommitRepository commits, int additions, int deletions, int changedFiles) {
        store(commits, Source.GIT, additions, deletions, changedFiles);
    }

    private void store(
            CommitRepository commits,
            Source source,
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable Integer changedFiles) {
        Instant now = Instant.now();
        // The commit message column requires a value even when the provider omits the subject.
        commits.upsertCommit(
                sha,
                Objects.requireNonNullElse(message, ""),
                messageBody,
                htmlUrl,
                authoredAt,
                committedAt,
                additions,
                deletions,
                changedFiles,
                now,
                repositoryId,
                author.userId(),
                committer.userId(),
                author.email(),
                committer.email(),
                source == Source.GIT ? now : null,
                source != Source.PROVIDER);
    }
}
