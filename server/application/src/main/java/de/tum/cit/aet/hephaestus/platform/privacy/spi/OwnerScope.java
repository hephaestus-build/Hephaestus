package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Collection;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Binds the workspace and account independently. Board and person operations have exclusive scopes. */
@Component
@RequiredArgsConstructor
public class OwnerScope {
    /** Marks a job with a stored owner or authorized maintenance that resolves the owner it operates on. */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    public @interface StoredOwnerOperation {}

    private final JdbcTemplate jdbc;

    public long fromPrincipal(PersonAct act) {
        long account = act.requireSelf();
        bind(account);
        return account;
    }

    /** The owner comes from the stored job or an admitted maintenance operation. */
    public void ofJob(long account) {
        bind(account);
    }

    /** Binds only the workspace of an admitted operation. A board requires its own transaction. */
    public void ofWorkspaceJob(long workspace) {
        requireTransaction();
        bindWorkspace(workspace);
    }

    private void bindWorkspace(long workspace) {
        String scope = jdbc.queryForObject("""
            SELECT CASE WHEN public.current_owner_board() IS NULL
                            AND NULLIF(pg_catalog.current_setting('hephaestus.owner_person', true), '') IS NULL
                            AND COALESCE(NULLIF(pg_catalog.current_setting('hephaestus.owner_slack_users', true), ''), '[]') = '[]'
                            AND COALESCE(NULLIF(pg_catalog.current_setting('hephaestus.owner_workspace', true), '')::bigint, ?) = ?
                        THEN pg_catalog.set_config('hephaestus.owner_workspace', ?::text, true) END
            """, String.class, workspace, workspace, workspace);
        if (scope == null) {
            throw new IllegalStateException("Workspace owner scope could not be set.");
        }
    }

    /**
     * Binds the workspace, or keeps the binding of a transaction that already carries it. The narrower binding of a
     * board stays: the step never switches the owner.
     */
    public void keepWorkspaceJob(long workspace) {
        requireTransaction();
        Long bound = jdbc.queryForObject(
                "SELECT NULLIF(pg_catalog.current_setting('hephaestus.owner_workspace', true), '')::bigint",
                Long.class);
        if (bound == null || bound != workspace) bindWorkspace(workspace);
    }

    /**
     * Runs one step of a maintenance transaction that spans workspaces, such as the removal of an item that two of them
     * import. The step keeps the locks and the rollback of its transaction: a second transaction would wait for them.
     * Write the pending changes of the entities before the step and at its end, because each write needs its own owner.
     * An account or a board never changes its workspace.
     */
    public void inWorkspaceJob(long workspace, Runnable step) {
        requireTransaction();
        runInWorkspace(workspace, step);
    }

    private void runInWorkspace(long workspace, Runnable step) {
        Long previous = jdbc.queryForObject(
                "SELECT NULLIF(pg_catalog.current_setting('hephaestus.owner_workspace', true), '')::bigint",
                Long.class);
        if (previous != null) {
            if (previous != workspace) throw new IllegalStateException("Cannot switch workspaces in a transaction.");
            step.run();
            return;
        }
        bindWorkspace(workspace);
        step.run();
        // A failed step rolls the transaction back, and the setting with it.
        jdbc.queryForObject("SELECT pg_catalog.set_config('hephaestus.owner_workspace', ?, true)", String.class, "");
    }

    /**
     * Runs the erasure of a personal space in the transaction that erases its person. Everything in the space belongs to
     * that person, so this is the one workspace that a bound person can enter. The person is bound again after it. A
     * caller without a bound person can enter each personal space, as it can with {@link #inWorkspaceJob}. Write the
     * pending changes of the entities before the erasure and at its end.
     */
    public void inErasedPersonalSpace(long space, Runnable erasure) {
        requireTransaction();
        var person = Objects.requireNonNull(jdbc.queryForObject(
                """
                SELECT p.person, p.slack_users, public.current_owner_board() IS NULL AND EXISTS (
                    SELECT 1 FROM public.workspace w WHERE w.id = ? AND w.personal_account_id = CASE
                        WHEN p.person = '' THEN COALESCE(public.current_owner_account(), w.personal_account_id)
                        ELSE public.current_owner_account() END) AS own
                FROM (SELECT COALESCE(pg_catalog.current_setting('hephaestus.owner_person', true), '') AS person,
                             COALESCE(pg_catalog.current_setting('hephaestus.owner_slack_users', true), '') AS slack_users) p
                """,
                (row, index) ->
                        new BoundPerson(row.getString("person"), row.getString("slack_users"), row.getBoolean("own")),
                space));
        if (!person.own()) throw new IllegalStateException("The workspace is not the personal space of this person.");
        bindPerson("", "");
        runInWorkspace(space, erasure);
        bindPerson(person.person(), person.slackUsers());
    }

    private record BoundPerson(String person, String slackUsers, boolean own) {}

    private void bindPerson(String person, String slackUsers) {
        jdbc.queryForObject(
                "SELECT pg_catalog.set_config('hephaestus.owner_person', ?, true)"
                        + " || pg_catalog.set_config('hephaestus.owner_slack_users', ?, true)",
                String.class,
                person,
                slackUsers);
    }

    /**
     * The owner is a board of a workspace, from the stored job or an admitted maintenance operation. A board worker
     * never binds an account, so the board's rows open and no person's rows do.
     */
    public void ofBoardJob(long workspace, long board) {
        requireTransaction();
        String scope = jdbc.queryForObject("""
            SELECT CASE WHEN public.current_owner_account() IS NULL
                            AND NULLIF(pg_catalog.current_setting('hephaestus.owner_person', true), '') IS NULL
                            AND COALESCE(NULLIF(pg_catalog.current_setting('hephaestus.owner_slack_users', true), ''), '[]') = '[]'
                            AND COALESCE(NULLIF(pg_catalog.current_setting('hephaestus.owner_workspace', true), '')::bigint, ?) = ?
                            AND (NULLIF(pg_catalog.current_setting('hephaestus.owner_workspace', true), '')::bigint IS NULL OR public.current_owner_board() IS NOT NULL)
                            AND COALESCE(public.current_owner_board(), ?) = ?
                        THEN pg_catalog.set_config('hephaestus.owner_workspace', ?::text, true)
                            || pg_catalog.set_config('hephaestus.owner_board', ?::text, true) END
            """, String.class, workspace, workspace, board, board, workspace, board);
        if (scope == null) {
            throw new IllegalStateException("Board owner scope could not be set.");
        }
    }

    /**
     * The owner is a person: the account, if there is one, and the Slack users among these identities, whose rows it may
     * read and delete in every workspace. An identity of another tool that has a team matches no such row, because the
     * table refuses an ID of its form. The last call decides about the Slack users, also with none.
     */
    public void ofPerson(@Nullable Long account, Collection<PersonIdentity> identities) {
        requireTransaction();
        if (account != null) bind(account);
        String scope = jdbc.queryForObject(
                """
                SELECT CASE WHEN NULLIF(pg_catalog.current_setting('hephaestus.owner_workspace', true), '')::bigint IS NULL AND public.current_owner_board() IS NULL
                    AND public.current_owner_account() IS NOT DISTINCT FROM ?::bigint
                    THEN pg_catalog.set_config('hephaestus.owner_person', jsonb_build_object(
                        'account', public.current_owner_account(), 'identities', COALESCE((
                            SELECT jsonb_agg(to_jsonb(i)) FROM unnest(?::bigint[], ?::text[], ?::text[]) i(provider, subject, team)
                        ), '[]'))::text, true)
                    || pg_catalog.set_config('hephaestus.owner_slack_users', COALESCE((
                        SELECT jsonb_agg(DISTINCT jsonb_build_object('team', i.team, 'user', i.subject))::text
                        FROM unnest(?::text[], ?::text[]) i(subject, team)
                        WHERE i.team IS NOT NULL), '[]'), true) END
                """,
                String.class,
                account,
                identities.stream().map(PersonIdentity::serverId).toArray(Long[]::new),
                identities.stream().map(PersonIdentity::subject).toArray(String[]::new),
                identities.stream().map(PersonIdentity::teamId).toArray(String[]::new),
                identities.stream().map(PersonIdentity::subject).toArray(String[]::new),
                identities.stream().map(PersonIdentity::teamId).toArray(String[]::new));
        if (scope == null) {
            throw new IllegalStateException("Person owner scope could not be set.");
        }
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Owner scope requires a database transaction.");
        }
    }

    private void bind(long account) {
        requireTransaction();
        String scope = jdbc.queryForObject("""
            SELECT CASE WHEN COALESCE(public.current_owner_account(), ?) = ? AND public.current_owner_board() IS NULL
                        THEN pg_catalog.set_config('hephaestus.owner_account', ?::text, true) END
            """, String.class, account, account, account);
        if (scope == null) {
            throw new IllegalStateException("Owner scope could not be set.");
        }
    }
}
