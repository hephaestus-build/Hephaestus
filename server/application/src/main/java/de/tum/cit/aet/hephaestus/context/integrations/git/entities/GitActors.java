package de.tum.cit.aet.hephaestus.context.integrations.git.entities;

import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitObservation.Actor;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** The only writer of Git names and addresses. A host account is optional, even after the host answered. */
@Repository
@Transactional
@RequiredArgsConstructor
@WorkspaceAgnostic("Each actor belongs to one shared Git repository")
public class GitActors {
    private final JdbcClient jdbc;
    private final CommitPersonAddresses addresses;
    private final CommitErasureRepository erasures;

    record Credit(String role, int ordinal, Actor actor) {}

    record Stored(long id, boolean erased) {}

    /** A capture has the original spelling. A push can omit the name, the address or both. */
    @Nullable
    Stored actor(long repository, long server, String sha, Credit credit, boolean host, boolean capture, boolean push) {
        Actor supplied = credit.actor();
        var previous = jdbc.sql("""
                SELECT a.id, a.name, a.email, a.erased, c.git_details_captured_at IS NOT NULL AS captured,
                       l.user_id, l.source
                FROM git.commit c JOIN git.commit_actor ca ON ca.commit_id = c.id
                JOIN git.actor a ON a.id = ca.actor_id
                LEFT JOIN git.actor_account l ON l.actor_id=a.id AND l.until IS NULL
                WHERE c.repository_id = ? AND c.sha = ? AND ca.role = ? AND ca.ordinal = ?
                FOR NO KEY UPDATE OF a
                """)
                .params(repository, sha, credit.role(), credit.ordinal())
                .query((row, i) -> new Previous(
                        row.getLong("id"),
                        row.getString("name"),
                        row.getString("email"),
                        row.getBoolean("erased"),
                        row.getBoolean("captured"),
                        row.getObject("user_id", Long.class),
                        row.getString("source")))
                .optional()
                .orElse(null);
        if (previous != null && previous.erased()) return new Stored(previous.id(), true);
        String email = Objects.requireNonNullElse(supplied.email(), previous == null ? "" : previous.email());
        String name = Objects.requireNonNullElse(supplied.name(), previous == null ? "" : previous.name());
        if (!capture
                && previous != null
                && (previous.captured() || (push && !previous.email().isEmpty()))) {
            email = previous.email();
            name = previous.name();
        }
        Long user = supplied.email() == null || supplied.email().equalsIgnoreCase(email) ? supplied.userId() : null;
        // Some pushes mask the address. It must not become a shared account lookup key.
        if (push
                && !email.contains("@")
                && (previous == null || previous.email().isEmpty())) email = "";
        boolean sameAddress = previous != null && previous.email().equalsIgnoreCase(email);
        if (previous != null && sameAddress && "HOST".equals(previous.source()) && (!host || user == null)) {
            user = previous.user();
            host = true;
        }
        // A name alone cannot be checked against an erasure.
        if (user == null && email.isBlank()) name = "";
        boolean erased = (!email.isBlank() && addresses.erased(server, email.strip()))
                || (user != null
                        && jdbc.sql("SELECT public.scm_user_erased(?)")
                                .param(user)
                                .query(Boolean.class)
                                .single());
        if (erased) {
            long id = jdbc.sql("INSERT INTO git.actor(repository_id, erased) VALUES (?, true) RETURNING id")
                    .param(repository)
                    .query(Long.class)
                    .single();
            return new Stored(id, true);
        }
        // A provider can name an erased co-author without identifying the trailer. A later fetch cannot
        // prove which unlinked name to restore. Keep existing roles and still accept verified accounts.
        if (credit.role().equals("CO_AUTHOR") && user == null && erasures.textErased(repository, sha)) {
            return previous == null ? null : new Stored(previous.id(), false);
        }
        if (previous != null
                && previous.email().equals(email)
                && previous.name().equals(name)) {
            if (user != null
                    && (!Objects.equals(user, previous.user()) || (host && !"HOST".equals(previous.source())))) {
                link(previous.id(), server, user, host);
            }
            return new Stored(previous.id(), false);
        }
        long id =
                jdbc.sql("""
            INSERT INTO git.actor AS existing(repository_id, name, email) VALUES (?, ?, ?)
            ON CONFLICT (repository_id, email, name) WHERE email <> '' DO UPDATE SET name = existing.name
            RETURNING id
            """).params(repository, name, email).query(Long.class).single();
        if (user != null) {
            link(id, server, user, host);
        }
        return new Stored(id, false);
    }

    private record Previous(
            long id,
            String name,
            String email,
            boolean erased,
            boolean captured,
            @Nullable Long user,
            @Nullable String source) {}

    private void link(long actor, long server, long user, boolean host) {
        jdbc.sql("""
            WITH candidate AS (
                SELECT id FROM provider_user WHERE id = ? AND server_id = ? AND NOT public.scm_user_erased(id)
            ), ended AS (
                UPDATE git.actor_account l SET until = GREATEST(since, statement_timestamp())
                FROM candidate c WHERE l.actor_id = ? AND l.until IS NULL AND ?
                    AND (l.source = 'PROFILE' OR l.user_id IS DISTINCT FROM c.id)
                RETURNING until
            )
            INSERT INTO git.actor_account(actor_id, user_id, source, since)
            SELECT ?, id, ?, COALESCE((SELECT until FROM ended), statement_timestamp()) FROM candidate
            ON CONFLICT (actor_id) WHERE until IS NULL DO NOTHING
            """)
                .params(user, server, actor, host, actor, host ? "HOST" : "PROFILE")
                .update();
    }

    void credit(long repository, long commit, Map<Credit, Stored> credits) {
        var replaced = new LinkedHashSet<Long>();
        boolean erase = false;
        for (var entry : credits.entrySet()) {
            var credit = entry.getKey();
            var actor = entry.getValue();
            long previous = jdbc.sql("""
                INSERT INTO git.commit_actor AS ca(repository_id, commit_id, role, ordinal, actor_id)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (commit_id, role, ordinal) DO UPDATE SET actor_id = excluded.actor_id
                WHERE ca.actor_id <> excluded.actor_id
                RETURNING coalesce(OLD.actor_id, 0)
                """)
                    .params(repository, commit, credit.role(), credit.ordinal(), actor.id())
                    .query(Long.class)
                    .optional()
                    .orElse(0L);
            if (previous != 0L) replaced.add(previous);
            if (actor.erased() && !credit.role().equals("COMMITTER")) erase = true;
        }
        // A capture can move a person from one role to another on the same commit.
        for (long previous : replaced) erasures.deleteDetachedActor(repository, previous);
        if (erase) erasures.eraseMessage(commit);
    }

    private record Origin(long repository, long server, String sha) {}

    /** Only the account on the same host can be the account that the host named. */
    public void upsertContributorByNativeUserId(
            Long commitId, @Nullable Long nativeUserId, String role, @Nullable String name, String email, int ordinal) {
        store(commitId, nativeUserId, role, name, email, ordinal, true);
    }

    public void upsertContributor(
            Long commitId, @Nullable Long userId, String role, @Nullable String name, String email, int ordinal) {
        store(commitId, userId, role, name, email, ordinal, false);
    }

    private void store(
            long commitId,
            @Nullable Long userId,
            String role,
            @Nullable String name,
            String email,
            int ordinal,
            boolean host) {
        var origin = jdbc.sql("""
            SELECT r.id, r.server_id, c.sha FROM git.commit c JOIN git.repository r ON r.id = c.repository_id
            WHERE c.id = ?
            """)
                .param(commitId)
                .query((row, i) -> new Origin(row.getLong(1), row.getLong(2), row.getString(3)))
                .single();
        if (host && userId != null) {
            userId = jdbc.sql("SELECT id FROM provider_user WHERE server_id = ? AND native_number = ?")
                    .params(origin.server(), userId)
                    .query(Long.class)
                    .optional()
                    .orElse(null);
        }
        var input = new Credit(role, ordinal, new Actor(userId, email, name));
        var stored = actor(origin.repository(), origin.server(), origin.sha(), input, host, false, false);
        if (stored != null) credit(origin.repository(), commitId, Map.of(input, stored));
    }

    /** The GitLab merge request names an account for this email. A prior answer remains authoritative. */
    public int backfillUserIdByEmail(String email, Long repositoryId, @Nullable Long userId) {
        if (userId == null) return 0;
        return jdbc.sql("""
            INSERT INTO git.actor_account (actor_id, user_id, source, since)
            SELECT a.id, u.id, 'HOST', statement_timestamp() FROM git.actor a
            JOIN git.repository r ON r.id = a.repository_id
            JOIN provider_user u ON u.server_id = r.server_id AND u.id = ?
            WHERE a.repository_id = ? AND lower(a.email) = lower(?) AND NOT public.scm_user_erased(u.id)
            ORDER BY a.id
            ON CONFLICT (actor_id) WHERE until IS NULL DO NOTHING
            """).params(userId, repositoryId, email).update();
    }
}
