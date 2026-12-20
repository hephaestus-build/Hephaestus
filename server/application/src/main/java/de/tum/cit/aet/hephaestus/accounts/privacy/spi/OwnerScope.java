package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Binds one owner to the database transaction that will use the rows. */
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

    /** Binds only the workspace of an admitted operation. A team or work place requires its own transaction. */
    public void ofWorkspaceJob(long workspace) {
        requireTransaction();
        String scope = jdbc.queryForObject("""
            SELECT CASE WHEN public.current_owner_account() IS NULL AND public.current_owner_team() IS NULL
                            AND public.current_owner_work_place() IS NULL
                            AND COALESCE(public.current_owner_workspace(), ?) = ?
                        THEN pg_catalog.set_config('hephaestus.owner_workspace', ?::text, true) END
            """, String.class, workspace, workspace, workspace);
        if (scope == null) {
            throw new IllegalStateException("Workspace owner scope could not be set.");
        }
    }

    /**
     * The owner is a project team of a workspace, from the stored job or an admitted maintenance operation. A team
     * worker never binds an account, so the team's rows open and no member's personal rows do.
     */
    public void ofTeamJob(long workspace, UUID team) {
        requireTransaction();
        String scope =
                jdbc.queryForObject("""
            SELECT CASE WHEN public.current_owner_account() IS NULL AND public.current_owner_work_place() IS NULL
                            AND COALESCE(public.current_owner_workspace(), ?) = ?
                            AND (public.current_owner_workspace() IS NULL OR public.current_owner_team() IS NOT NULL)
                            AND COALESCE(public.current_owner_team(), CAST(? AS uuid)) = CAST(? AS uuid)
                        THEN pg_catalog.set_config('hephaestus.owner_workspace', ?::text, true)
                            || pg_catalog.set_config('hephaestus.owner_team', ?, true) END
            """, String.class, workspace, workspace, team, team, workspace, team.toString());
        if (scope == null) {
            throw new IllegalStateException("Team owner scope could not be set.");
        }
    }

    /**
     * The owner is the work place of a workspace, the reviewed item of a sealed review (ADR 0160, amendment of
     * 2026-12-08), from the stored job or an admitted maintenance operation. A work place worker never binds an account
     * or a team, so only the work place's own rows open, and no person's or team's row does.
     */
    public void ofWorkPlaceJob(long workspace, long workPlace) {
        requireTransaction();
        String scope = jdbc.queryForObject(
                """
            SELECT CASE WHEN public.current_owner_account() IS NULL AND public.current_owner_team() IS NULL
                            AND COALESCE(public.current_owner_workspace(), ?) = ?
                            AND (public.current_owner_workspace() IS NULL OR public.current_owner_work_place() IS NOT NULL)
                            AND COALESCE(public.current_owner_work_place(), ?) = ?
                        THEN pg_catalog.set_config('hephaestus.owner_workspace', ?::text, true)
                            || pg_catalog.set_config('hephaestus.owner_work_place', ?::text, true) END
            """, String.class, workspace, workspace, workPlace, workPlace, workspace, workPlace);
        if (scope == null) {
            throw new IllegalStateException("Work place owner scope could not be set.");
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
            SELECT CASE WHEN COALESCE(public.current_owner_account(), ?) = ? AND public.current_owner_team() IS NULL
                            AND public.current_owner_work_place() IS NULL AND public.current_owner_workspace() IS NULL
                        THEN pg_catalog.set_config('hephaestus.owner_account', ?::text, true) END
            """, String.class, account, account, account);
        if (scope == null) {
            throw new IllegalStateException("Owner scope could not be set.");
        }
    }
}
