package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.util.Collection;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
@RequiredArgsConstructor
public class AccountOwnerScope implements OwnerScope {
    private final JdbcTemplate jdbc;

    @Override
    public long fromPrincipal(PersonAct act) {
        long account = act.requireSelf();
        bind(account);
        return account;
    }

    @Override
    public void ofJob(long account) {
        bind(account);
    }

    @Override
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

    @Override
    public void keepWorkspaceJob(long workspace) {
        requireTransaction();
        Long bound = jdbc.queryForObject(
                "SELECT NULLIF(pg_catalog.current_setting('hephaestus.owner_workspace', true), '')::bigint",
                Long.class);
        if (bound == null || bound != workspace) bindWorkspace(workspace);
    }

    @Override
    public void inWorkspaceJob(long workspace, Runnable step) {
        requireTransaction();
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

    @Override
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

    @Override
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
