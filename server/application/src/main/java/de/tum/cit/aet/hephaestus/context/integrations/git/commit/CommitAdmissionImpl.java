package de.tum.cit.aet.hephaestus.context.integrations.git.commit;

import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitContributorRepository.Credit;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitContributorRepository.Stored;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitObservation.Actor;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CoAuthor;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

@RequiredArgsConstructor
class CommitAdmissionImpl implements CommitAdmission {
    private final CommitErasureRepository repositories;
    private final CommitContributorRepository actors;
    private final JdbcClient jdbc;

    @Override
    public void upsertPushedCommit(CommitObservation commit, int changedFiles, Instant now) {
        store(commit, null, null, changedFiles, now, false, false, true);
    }

    @Override
    public void upsertCommit(
            CommitObservation commit,
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable Integer changedFiles,
            Instant now,
            boolean captured,
            boolean profile) {
        store(commit, additions, deletions, changedFiles, now, captured, profile, false);
    }

    private void store(
            CommitObservation commit,
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable Integer changedFiles,
            Instant now,
            boolean captured,
            boolean profile,
            boolean push) {
        long repository = commit.repositoryId();
        long server = repositories.serverOf(repository);
        var credits = new ArrayList<Credit>();
        credits.add(new Credit("AUTHOR", 0, commit.author()));
        credits.add(new Credit("COMMITTER", 0, commit.committer()));
        String message = Objects.requireNonNullElse(commit.message(), "");
        var trailers = CoAuthor.from(
                message + "\n" + Objects.requireNonNullElse(commit.messageBody(), ""),
                commit.author().email());
        for (int i = 0; i < trailers.size(); i++) {
            var trailer = trailers.get(i);
            credits.add(new Credit("CO_AUTHOR", i + 1, new Actor(null, trailer.email(), trailer.name())));
        }
        // Two captures can have the same authors in opposite roles. Acquire their keys in one order.
        credits.sort(Comparator.comparing(
                        (Credit c) -> Objects.requireNonNullElse(c.actor().email(), ""))
                .thenComparing(c -> Objects.requireNonNullElse(c.actor().name(), "")));
        var stored = new LinkedHashMap<Credit, Stored>();
        boolean erased = false;
        for (var credit : credits) {
            var actor = actors.actor(repository, server, commit.sha(), credit, !profile, captured, push);
            if (actor == null) continue;
            if (actor.erased() && !credit.role().equals("COMMITTER")) erased = true;
            stored.put(credit, actor);
        }
        long id = jdbc.sql("""
            INSERT INTO git.commit AS c (repository_id, sha, message, message_body, authored_at, committed_at,
                additions, deletions, changed_files, last_sync_at, created_at, updated_at, git_details_captured_at,
                text_erased)
            VALUES (:repository, :sha, :message, :body, :authored, :committed, COALESCE(:additions, 0),
                COALESCE(:deletions, 0), COALESCE(:files, 0), :now, NOW(), NOW(), :capture, :erased)
            ON CONFLICT (sha, repository_id) DO UPDATE SET
                text_erased = c.text_erased OR excluded.text_erased,
                message = CASE WHEN c.git_details_captured_at IS NOT NULL OR (:push AND c.message <> '')
                    THEN c.message ELSE excluded.message END,
                message_body = CASE WHEN :push OR c.git_details_captured_at IS NOT NULL
                    THEN COALESCE(c.message_body, excluded.message_body) ELSE COALESCE(excluded.message_body, c.message_body) END,
                authored_at = CASE WHEN :push OR c.git_details_captured_at IS NOT NULL
                    THEN c.authored_at ELSE excluded.authored_at END,
                committed_at = CASE WHEN :push OR c.git_details_captured_at IS NOT NULL
                    THEN c.committed_at ELSE excluded.committed_at END,
                additions = CASE WHEN c.git_details_captured_at IS NOT NULL THEN c.additions ELSE COALESCE(:additions, c.additions) END,
                deletions = CASE WHEN c.git_details_captured_at IS NOT NULL THEN c.deletions ELSE COALESCE(:deletions, c.deletions) END,
                changed_files = CASE WHEN c.git_details_captured_at IS NOT NULL OR (:push AND c.changed_files <> 0)
                    THEN c.changed_files ELSE COALESCE(:files, c.changed_files) END,
                last_sync_at = excluded.last_sync_at, updated_at = NOW(),
                git_details_captured_at = COALESCE(excluded.git_details_captured_at, c.git_details_captured_at)
            RETURNING id
            """)
                .param("repository", repository)
                .param("sha", commit.sha())
                .param("message", message)
                .param("body", commit.messageBody())
                .param("authored", timestamp(commit.authoredAt()))
                .param("committed", timestamp(commit.committedAt()))
                .param("additions", additions)
                .param("deletions", deletions)
                .param("files", changedFiles)
                .param("now", Timestamp.from(now))
                .param("capture", captured ? Timestamp.from(now) : null)
                .param("push", push)
                .param("erased", erased)
                .query(Long.class)
                .single();
        stored.forEach((credit, actor) -> actors.credit(repository, id, credit, actor));
    }

    private static @Nullable Timestamp timestamp(@Nullable Instant at) {
        return at == null ? null : Timestamp.from(at);
    }
}
